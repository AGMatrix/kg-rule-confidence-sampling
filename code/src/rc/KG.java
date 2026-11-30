package rc;

import java.util.Arrays;
import java.util.HashSet;

/** Adjacency of one set of triples, in both directions. */
final class KG {
    final int nEnt, nRel;
    /** adj[2*rel + inv]: 0/1 matrix of the relation (inv = 1: transposed). */
    final Csr[] adj;
    /** Neighbour lists in triple order, duplicates kept (as the Python lists): x -> (rel, inv, y). */
    final int[] nbPtr, nbAtom, nbEnt;
    final HashSet<Long> facts = new HashSet<>();
    /** Sorted distinct (h,t) pairs per relation, encoded h*nEnt + t. */
    final long[][] pairsByRel;

    KG(int[] h, int[] r, int[] t, int nEnt, int nRel) {
        this.nEnt = nEnt;
        this.nRel = nRel;
        int m = h.length;
        adj = new Csr[2 * nRel];
        int[] cnt = new int[nRel];
        for (int k = 0; k < m; k++) cnt[r[k]]++;
        int[][] hh = new int[nRel][], tt = new int[nRel][];
        for (int q = 0; q < nRel; q++) { hh[q] = new int[cnt[q]]; tt[q] = new int[cnt[q]]; }
        int[] fill = new int[nRel];
        for (int k = 0; k < m; k++) { int q = r[k]; hh[q][fill[q]] = h[k]; tt[q][fill[q]] = t[k]; fill[q]++; }
        pairsByRel = new long[nRel][];
        for (int q = 0; q < nRel; q++) {
            Csr a = Csr.fromCoo(nEnt, nEnt, hh[q], tt[q], null, cnt[q]).withValues(1.0); // duplicates count once
            adj[2 * q] = a;
            adj[2 * q + 1] = a.transpose();
            long[] pr = new long[a.nnz()];
            int w = 0;
            for (int i = 0; i < nEnt; i++)
                for (int p = a.ptr[i]; p < a.ptr[i + 1]; p++) pr[w++] = (long) i * nEnt + a.idx[p];
            pairsByRel[q] = pr;     // CSR order = sorted by (h, t)
        }
        nbPtr = new int[nEnt + 1];
        for (int k = 0; k < m; k++) { nbPtr[h[k] + 1]++; nbPtr[t[k] + 1]++; }
        for (int i = 0; i < nEnt; i++) nbPtr[i + 1] += nbPtr[i];
        nbAtom = new int[2 * m];
        nbEnt = new int[2 * m];
        int[] pos = Arrays.copyOf(nbPtr, nEnt);
        for (int k = 0; k < m; k++) {
            facts.add(factKey(h[k], r[k], t[k]));
            int p = pos[h[k]]++;
            nbAtom[p] = 2 * r[k];
            nbEnt[p] = t[k];
            p = pos[t[k]]++;
            nbAtom[p] = 2 * r[k] + 1;
            nbEnt[p] = h[k];
        }
    }

    long factKey(int h, int r, int t) { return ((long) h * nRel + r) * nEnt + t; }

    boolean hasFact(int h, int r, int t) { return facts.contains(factKey(h, r, t)); }
}
