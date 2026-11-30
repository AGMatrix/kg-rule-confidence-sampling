package rc;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Cyclic path rules: bottom-up mining and exact confidence.
 *
 * Confidence follows AnyBURL (Meilicke et al. 2024) and the class notes (fc.pdf):
 *   body = number of distinct (X,Y) pairs that satisfy the body,
 *   supp = number of those pairs where h(X,Y) also holds, conf = supp / body.
 * Object identity (OI): every variable binds a different entity, as in AnyBURL.
 */
final class Rules {
    private Rules() {}

    // ------------------------------------------------------------------ mining

    /**
     * Step 1 of mining: sample cyclic paths. For each relation r, draw up to
     * samplesPerRel training facts r(x,y) and collect up to pathsPerFact random OI
     * paths x ~> y of each length 1..maxLen that avoid the edge r(x,y) itself; with
     * that edge they close a cycle. Step 2 (rulesFromPaths) is done inline: each
     * sampled cycle, with its entities replaced by variables, counts once for its rule.
     */
    static Map<Rule, Integer> sampleCyclicPathsAndCount(KG kg, int maxLen, int samplesPerRel,
                                                        int pathsPerFact, long seed) {
        PyRandom rng = new PyRandom(seed);
        Map<Rule, Integer> seen = new HashMap<>();
        for (int r = 0; r < kg.nRel; r++) {
            long[] pairs = kg.pairsByRel[r];
            if (pairs.length == 0) continue;
            int[] pick = rng.sampleIndices(pairs.length, Math.min(samplesPerRel, pairs.length));
            for (int pi : pick) {
                int x = (int) (pairs[pi] / kg.nEnt), y = (int) (pairs[pi] % kg.nEnt);
                for (int L = 1; L <= maxLen; L++)
                    for (int[] body : paths(kg, x, y, L, r, pathsPerFact, rng))
                        seen.merge(new Rule(r, body), 1, Integer::sum);
            }
        }
        return seen;
    }

    /** Step 2 of mining: keep rules produced by at least minSupp distinct head facts. */
    static Map<Rule, Integer> rulesFromPaths(Map<Rule, Integer> seen, int minSupp) {
        Map<Rule, Integer> out = new HashMap<>();
        for (Map.Entry<Rule, Integer> e : seen.entrySet()) if (e.getValue() >= minSupp) out.put(e.getKey(), e.getValue());
        return out;
    }

    /** Bottom-up, AnyBURL style: rule -> number of head facts that produced it. */
    static Map<Rule, Integer> mineCounts(KG kg, int maxLen, int samplesPerRel) {
        return rulesFromPaths(sampleCyclicPathsAndCount(kg, maxLen, samplesPerRel, 50, 0), 2);
    }

    /** Mined rules in sorted order (as Python's sorted(counts)). */
    static List<Rule> mine(KG kg, int maxLen, int samplesPerRel) {
        List<Rule> l = new ArrayList<>(mineCounts(kg, maxLen, samplesPerRel).keySet());
        Collections.sort(l);
        return l;
    }

    /** Up to cap distinct bodies of OI paths x ~> y of exactly maxLen atoms, by randomised DFS. */
    static List<int[]> paths(KG kg, int x, int y, int maxLen, int skipRel, int cap, PyRandom rng) {
        Dfs d = new Dfs(kg, x, y, maxLen, skipRel, cap, rng);
        int[] visited = new int[maxLen + 1];
        visited[0] = x;
        d.dfs(x, new int[0], visited, 1);
        return new ArrayList<>(d.found.values());
    }

    private static final class Dfs {
        final KG kg;
        final int x, y, maxLen, skipRel, cap;
        final PyRandom rng;
        int budget = 20000;                          // edge expansions per head fact (hubs)
        final Map<Rule, int[]> found = new HashMap<>();

        Dfs(KG kg, int x, int y, int maxLen, int skipRel, int cap, PyRandom rng) {
            this.kg = kg; this.x = x; this.y = y; this.maxLen = maxLen; this.skipRel = skipRel;
            this.cap = cap; this.rng = rng;
        }

        void dfs(int node, int[] path, int[] visited, int nVisited) {
            if (found.size() >= cap || path.length == maxLen) return;
            int lo = kg.nbPtr[node], n = kg.nbPtr[node + 1] - lo;
            int[] order = rng.sampleIndices(n, n);
            for (int o : order) {
                int atom = kg.nbAtom[lo + o], nxt = kg.nbEnt[lo + o];
                budget--;
                if (found.size() >= cap || budget < 0) return;
                int r = Rule.rel(atom);
                boolean isSkip = Rule.inv(atom) == 0
                        ? (node == x && r == skipRel && nxt == y)
                        : (nxt == x && r == skipRel && node == y);
                if (isSkip) continue;
                int[] nw = java.util.Arrays.copyOf(path, path.length + 1);
                nw[path.length] = atom;
                if (nxt == y) {
                    if (nw.length == maxLen) found.putIfAbsent(new Rule(-1, nw), nw);
                } else if (!contains(visited, nVisited, nxt)) {
                    int[] v2 = visited.clone();
                    v2[nVisited] = nxt;
                    dfs(nxt, nw, v2, nVisited + 1);
                }
            }
        }
    }

    private static boolean contains(int[] a, int n, int v) {
        for (int i = 0; i < n; i++) if (a[i] == v) return true;
        return false;
    }

    // ---------------------------------------------------------- exact confidence

    /** Weighted OI path sums for two atoms: X -> Z -> Y with Z != X and Z != Y. */
    static Csr oiLen2(Csr a, Csr b) {
        double[] da = a.diagonal(), db = b.diagonal();
        double[] dd = new double[da.length];
        for (int i = 0; i < dd.length; i++) dd[i] = da[i] * db[i];
        return a.mul(b).add(b.rowScale(da), -1).add(a.colScale(db), -1).addDiag(dd);
    }

    /**
     * Weighted OI path sums X -> A1 -> A2 -> Y with X, A1, A2, Y pairwise distinct
     * (X != Y is left to the caller). Works for 0/1 matrices (path counts) and for
     * row-normalised matrices (walk probabilities).
     */
    static Csr oiLen3(Csr a1, Csr a2, Csr a3) {
        a1 = a1.noDiag(); a2 = a2.noDiag(); a3 = a3.noDiag();          // X!=A1, A1!=A2, A2!=Y
        Csr a12 = a1.mul(a2);
        Csr c = a12.mul(a3);
        c = c.add(a3.rowScale(a12.diagonal()), -1);                      // remove A2 == X
        c = c.add(a1.colScale(Csr.diagOfProduct(a2, a3)), -1);           // remove A1 == Y
        c = c.add(a1.hadamard(a2.transpose()).hadamard(a3), 1);          // added back: both
        return c;
    }

    /** 0/1 matrix of the (X,Y) pairs that satisfy the body under object identity. */
    static Csr bodyPairs(KG kg, int[] body) {
        if (body.length == 1) return kg.adj[body[0]].filter(0.5, true, 1, true);
        if (body.length == 2) return oiLen2(kg.adj[body[0]], kg.adj[body[1]]).filter(0.5, true, 1, true);
        if (body.length == 3)
            return oiLen3(kg.adj[body[0]], kg.adj[body[1]], kg.adj[body[2]]).filter(0.5, true, 1, true);
        return pairsEnum(kg, body);
    }

    private static Csr pairsEnum(KG kg, int[] body) {
        IntList rows = new IntList(), cols = new IntList();
        Csr first = kg.adj[body[0]];
        for (int x = 0; x < kg.nEnt; x++) {
            if (first.rowNnz(x) == 0) continue;
            Set<Integer> ends = new LinkedHashSet<>();
            int[] visited = new int[body.length + 1];
            visited[0] = x;
            enumerate(kg, body, x, 0, visited, 1, ends);
            for (int y : ends) { rows.add(x); cols.add(y); }
        }
        return Csr.fromCoo(kg.nEnt, kg.nEnt, rows.toArray(), cols.toArray(), null, rows.size());
    }

    private static void enumerate(KG kg, int[] body, int node, int i, int[] visited, int nv, Set<Integer> ends) {
        Csr m = kg.adj[body[i]];
        for (int p = m.ptr[node]; p < m.ptr[node + 1]; p++) {
            int nxt = m.idx[p];
            if (contains(visited, nv, nxt)) continue;          // OI: every variable is a new entity
            if (i == body.length - 1) ends.add(nxt);
            else {
                visited[nv] = nxt;
                enumerate(kg, body, nxt, i + 1, visited, nv + 1, ends);
            }
        }
    }

    /** {supp, body}. */
    static long[] exactConfidence(KG kg, Rule rule) {
        Csr pairs = bodyPairs(kg, rule.body);
        return new long[]{pairs.hadamard(kg.adj[2 * rule.head]).nnz(), pairs.nnz()};
    }

    /** Slow, obviously-correct check: enumerate every OI grounding by DFS. {supp, body}. */
    static long[] bruteForceConfidence(KG kg, Rule rule) {
        HashSet<Long> pairs = new HashSet<>();
        for (int x = 0; x < kg.nEnt; x++) {
            Set<Integer> ends = new HashSet<>();
            int[] visited = new int[rule.len() + 1];
            visited[0] = x;
            enumerate(kg, rule.body, x, 0, visited, 1, ends);
            for (int y : ends) pairs.add((long) x * kg.nEnt + y);
        }
        long supp = 0;
        for (long k : pairs) if (kg.hasFact((int) (k / kg.nEnt), rule.head, (int) (k % kg.nEnt))) supp++;
        return new long[]{supp, pairs.size()};
    }

    /** Number of (not necessarily OI) body paths; cheap upper bound on the exact join. */
    static double nPaths(KG kg, int[] body) {
        double[] v = new double[kg.nEnt];
        java.util.Arrays.fill(v, 1.0);
        for (int i = body.length - 1; i >= 0; i--) v = kg.adj[body[i]].mulVec(v);
        double s = 0;
        for (double d : v) s += d;
        return s;
    }

    /**
     * Exact counts for CWA and both PCA confidences (class notes fc.pdf):
     * {supp, body (CWA), body_s (pairs with h(x,_) in G), body_o (pairs with h(_,y) in G)}.
     */
    static long[] exactAll(KG kg, Rule rule) {
        Csr pairs = bodyPairs(kg, rule.body);
        Csr H = kg.adj[2 * rule.head];
        boolean[] dom = H.rowHasEntry(), rng = H.colHasEntry();
        long bs = 0, bo = 0;
        for (int i = 0; i < pairs.rows; i++)
            for (int p = pairs.ptr[i]; p < pairs.ptr[i + 1]; p++) {
                if (dom[i]) bs++;
                if (rng[pairs.idx[p]]) bo++;
            }
        return new long[]{pairs.hadamard(H).nnz(), pairs.nnz(), bs, bo};
    }
}
