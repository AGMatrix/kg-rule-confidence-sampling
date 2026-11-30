package rc;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.random.RandomGenerator;

/**
 * Sampling-based rule confidence (Vedant's + Samuel's components).
 *
 * Walk sampler (AnyBURL-style): pick a start entity X uniformly from the start set S
 * (entities with an edge for the first body atom), then for every body atom move to a
 * uniformly random neighbour along that relation/direction. A walk that dead-ends or
 * revisits an entity (object identity) is a failed attempt. A successful walk yields a
 * body pair (X, Y).
 *
 * Estimators
 *   naive  fraction of DISTINCT sampled pairs whose head h(X,Y) holds (the paper's
 *          estimate; biased because pairs are not drawn uniformly)
 *   ht     Horvitz-Thompson / Hajek ratio over distinct pairs, using the exact inclusion
 *          probability 1 - (1 - pi(x,y))^attempts (C1)
 *   snis   self-normalised importance sampling over walks, weight 1/pi (C1)
 *
 * pi(x,y) = P(one attempt ends in (x,y)) = (1/|S|) * sum over OI paths of prod 1/deg.
 *
 * Targets (class notes fc.pdf): cwa, pcas, pcao, all from the same walks.
 *
 * Stopping rules
 *   heuristic  attempt budget, distinct-pair cap, duplicate streak (paper-style;
 *              DEFAULTS STILL TO BE CHECKED AGAINST SECTION 3.4)
 *   hoeffding  class notes (est.pdf): fixed n = ceil(ln(2/alpha) / (2 eps^2)) distinct pairs
 *   wilson     stop when the Wilson half-width on the naive estimate &lt; eps (optional stopping)
 *   cs         anytime-valid betting confidence sequence on the importance-weighted
 *              target (Waudby-Smith &amp; Ramdas); width &lt; 2 eps (C2)
 */
final class Sampler {
    // paper-style heuristic defaults (verify against Meilicke et al. 2024, Sec. 3.4)
    static final int ATTEMPT_BUDGET = 20000;
    static final int PAIR_CAP = 1000;
    static final int DUP_STREAK = 500;
    static final String[] TARGETS = {"cwa", "pcas", "pcao"};

    static int hoeffdingN(double eps, double alpha) {
        return (int) Math.ceil(Math.log(2 / alpha) / (2 * eps * eps));
    }

    final KG kg;
    final Rule rule;
    final boolean edgeStart;
    final Csr[] mats;
    final int[] S;
    final int nEdges;
    final int[] edgeSrc;
    final Csr head;
    final boolean[] dom, rng;
    final Csr pi;
    final double wmax;

    /**
     * mode "entity": X uniform over the start set (paper-style).
     * mode "edge": first atom grounded by a uniformly random edge, which removes the
     * first degree factor from the weight bound.
     */
    Sampler(KG kg, Rule rule, String mode) {
        this.kg = kg;
        this.rule = rule;
        this.edgeStart = mode.equals("edge");
        int n = rule.len();
        mats = new Csr[n];
        for (int i = 0; i < n; i++) mats[i] = kg.adj[rule.body[i]];
        Csr m0 = mats[0];
        IntList s = new IntList();
        for (int i = 0; i < m0.rows; i++) if (m0.rowNnz(i) > 0) s.add(i);
        S = s.toArray();
        nEdges = m0.nnz();
        edgeSrc = new int[nEdges];
        for (int i = 0; i < m0.rows; i++) for (int p = m0.ptr[i]; p < m0.ptr[i + 1]; p++) edgeSrc[p] = i;
        head = kg.adj[2 * rule.head];
        dom = head.rowHasEntry();
        rng = head.colHasEntry();
        // walk probabilities, OI-corrected, normalised to P(attempt ends in (x,y))
        Csr[] P = new Csr[n];
        for (int i = 0; i < n; i++) {
            double[] inv = new double[mats[i].rows];
            for (int r = 0; r < inv.length; r++) inv[r] = 1.0 / Math.max(mats[i].rowNnz(r), 1);
            P[i] = mats[i].rowScale(inv);
        }
        if (edgeStart) P[0] = mats[0].scale((double) S.length / nEdges);
        Csr Pi = n == 1 ? P[0] : n == 2 ? Rules.oiLen2(P[0], P[1]) : Rules.oiLen3(P[0], P[1], P[2]);
        pi = Pi.filter(1e-15, false, 1.0 / S.length, true);
        // bound on the importance weight 1/(|S| pi): product of max degrees
        double prod = 1;
        for (int i = edgeStart ? 1 : 0; i < n; i++) prod *= mats[i].maxRowNnz();
        wmax = edgeStart ? prod * nEdges / S.length : prod;
    }

    /** n attempts; successful walks are written to X, Y. Returns how many succeeded. */
    int walks(int n, RandomGenerator g, int[] X, int[] Y) {
        int ok = 0;
        int len = mats.length;
        int[] nodes = new int[len + 1];
        for (int a = 0; a < n; a++) {
            int k, cur, from;
            if (edgeStart) {
                int e = g.nextInt(nEdges);
                int x = edgeSrc[e], first = mats[0].idx[e];
                if (first == x) continue;
                nodes[0] = x; nodes[1] = first; k = 2; cur = first; from = 1;
            } else {
                int x = S[g.nextInt(S.length)];
                nodes[0] = x; k = 1; cur = x; from = 0;
            }
            boolean good = true;
            for (int i = from; i < len && good; i++) {
                Csr m = mats[i];
                int deg = m.rowNnz(cur);
                if (deg == 0) { good = false; break; }
                int nxt = m.idx[m.ptr[cur] + (int) Math.floor(g.nextDouble() * deg)];
                for (int j = 0; j < k; j++) if (nodes[j] == nxt) { good = false; break; }   // object identity
                nodes[k++] = nxt;
                cur = nxt;
            }
            if (!good) continue;
            X[ok] = nodes[0];
            Y[ok] = cur;
            ok++;
        }
        return ok;
    }

    boolean member(int t, int x, int y) {
        return t == 0 || (t == 1 ? dom[x] : rng[y]);
    }

    // -------------------------------------------------------------- intervals

    static double[] wilson(double k, double n) {
        double z = 1.959964;
        if (n == 0) return new double[]{0.0, 1.0};
        double p = k / n, d = 1 + z * z / n;
        double c = (p + z * z / (2 * n)) / d;
        double h = z * Math.sqrt(p * (1 - p) / n + z * z / (4 * n * n)) / d;
        return new double[]{c - h, c + h};
    }

    /**
     * Anytime-valid CS for theta solving E[w (h - theta)] = 0, with w in [0, 1].
     * Hedged-capital betting (Waudby-Smith &amp; Ramdas 2024) on a grid of theta.
     * With w == 1 this is the CS for a Bernoulli mean.
     */
    static final class BettingCS {
        final double alpha, thr;
        final double[] c, logKp, logKm, sumY, sumSq;
        final boolean[] alive;
        long t = 0;

        BettingCS(double alpha) { this(alpha, 201); }

        BettingCS(double alpha, int grid) {
            this.alpha = alpha;
            c = new double[grid];
            double step = 1.0 / (grid - 1);                // as numpy.linspace(0, 1, grid)
            for (int i = 0; i < grid; i++) c[i] = i * step;
            c[grid - 1] = 1.0;
            logKp = new double[grid]; logKm = new double[grid];
            sumY = new double[grid]; sumSq = new double[grid];
            alive = new boolean[grid];
            Arrays.fill(alive, true);
            thr = Math.log(1 / alpha);
        }

        /**
         * Add a batch of observations. The betting fraction is fixed from the data seen
         * BEFORE the batch, so it stays predictable (validity holds).
         */
        void update(double[] w0, double[] h0, int n0) {
            int n = 0;
            double[] w = new double[n0], h = new double[n0];
            for (int j = 0; j < n0; j++) if (w0[j] > 0) { w[n] = w0[j]; h[n] = h0[j]; n++; }  // zero weight: no change
            if (n == 0) return;
            double l2a = 2 * Math.log(2 / alpha);
            double[] tj = new double[n], ltj = new double[n];
            for (int j = 0; j < n; j++) { tj[j] = t + 1 + j; ltj[j] = Math.log(tj[j] + 1); }
            for (int g = 0; g < c.length; g++) {
                double cg = c[g];
                double var = (0.25 + sumSq[g]) / (t + 1);
                double capP = 0.5 / Math.max(cg, 1e-9), capM = 0.5 / Math.max(1 - cg, 1e-9);
                double mu = sumY[g] / Math.max(t, 1);
                double kp = 0, km = 0, sy = 0, sq = 0;
                for (int j = 0; j < n; j++) {
                    double lam = Math.sqrt(l2a / (var * tj[j] * ltj[j]));
                    double lp = Math.min(lam, capP), lm = Math.min(lam, capM);
                    double y = w[j] * (h[j] - cg);
                    kp += Math.log1p(lp * y);
                    km += Math.log1p(-lm * y);
                    sy += y;
                    sq += (y - mu) * (y - mu);
                }
                logKp[g] += kp;
                logKm[g] += km;
                sumSq[g] += sq;
                sumY[g] += sy;
                double a = logKp[g], b = logKm[g];
                double mx = Math.max(a, b);
                double K = (mx == Double.NEGATIVE_INFINITY ? mx : mx + Math.log1p(Math.exp(-Math.abs(a - b)))) - Math.log(2);
                alive[g] &= K < thr;                             // running intersection
            }
            t += n;
        }

        double[] interval() {
            int lo = -1, hi = -1;
            for (int g = 0; g < c.length; g++) if (alive[g]) { if (lo < 0) lo = g; hi = g; }
            if (lo < 0) return new double[]{Double.NaN, Double.NaN};
            return new double[]{c[lo], c[hi]};
        }
    }

    // --------------------------------------------------------------- one run

    /** One stop or checkpoint record: (name or checkpoint, target, state). */
    static final class Rec {
        final String name;
        final int checkpoint;
        final String target;
        final LinkedHashMap<String, Object> state;

        Rec(String name, int checkpoint, String target, LinkedHashMap<String, Object> state) {
            this.name = name; this.checkpoint = checkpoint; this.target = target; this.state = state;
        }
    }

    static final class RunResult {
        final List<Rec> traj = new ArrayList<>(), stops = new ArrayList<>();

        LinkedHashMap<String, Object> stop(String name, String target) {
            for (Rec r : stops) if (r.name.equals(name) && r.target.equals(target)) return r.state;
            return null;
        }
    }

    /**
     * Sample up to maxAttempts walks for one rule.
     * traj: state at fixed successful-walk counts; stops: state when each stopping rule fires.
     */
    RunResult run(RandomGenerator g, int[] checkpoints, double eps, double alpha, int batch, int maxAttempts) {
        return new Run(g, eps, alpha).go(checkpoints, batch, maxAttempts);
    }

    RunResult run(RandomGenerator g, int[] checkpoints) {
        return run(g, checkpoints, 0.05, 0.05, 50, ATTEMPT_BUDGET);
    }

    private final class Run {
        final RandomGenerator g;
        final double eps, alpha;
        final IntList xs = new IntList(), ys = new IntList();
        final List<Boolean> hs = new ArrayList<>();
        final DoubleList ps = new DoubleList();
        final HashSet<Long> seen = new HashSet<>();
        long attempts = 0, succ = 0;
        int dupStreak = 0;
        final long[] hk = new long[3], nd = new long[3];
        final double[] sw = new double[3], swh = new double[3];
        final BettingCS[] cs = new BettingCS[3];
        final BettingCS csWalk;
        final HashSet<String> fired = new HashSet<>();
        final RunResult res = new RunResult();

        Run(RandomGenerator g, double eps, double alpha) {
            this.g = g; this.eps = eps; this.alpha = alpha;
            for (int t = 0; t < 3; t++) cs[t] = new BettingCS(alpha);
            csWalk = new BettingCS(alpha);           // control: CWA on raw walk outcomes
        }

        LinkedHashMap<String, Object> state(int t) {
            long n = nd[t];
            LinkedHashMap<String, Object> st = new LinkedHashMap<>();
            st.put("attempts", attempts);
            st.put("walks", succ);
            st.put("distinct", n);
            st.put("naive", n > 0 ? (double) hk[t] / n : Double.NaN);
            st.put("snis", sw[t] != 0 ? swh[t] / sw[t] : Double.NaN);
            if (n > 0) {
                double num = 0, den = 0;
                for (int i = 0; i < xs.size(); i++) {
                    if (!member(t, xs.get(i), ys.get(i))) continue;
                    double p = Math.min(ps.get(i), 1 - 1e-12);
                    double incl = -Math.expm1(attempts * Math.log1p(-p));
                    if (hs.get(i)) num += 1 / incl;
                    den += 1 / incl;
                }
                st.put("ht", num / den);
            } else st.put("ht", Double.NaN);
            double[] wl = wilson(hk[t], n);
            st.put("wil_lo", wl[0]);
            st.put("wil_hi", wl[1]);
            double[] iv = cs[t].interval();
            st.put("cs_lo", iv[0]);
            st.put("cs_hi", iv[1]);
            double[] cw = t == 0 ? csWalk.interval() : new double[]{Double.NaN, Double.NaN};
            st.put("csn_lo", cw[0]);
            st.put("csn_hi", cw[1]);
            return st;
        }

        void fire(String name, int t) {
            if (fired.add(name + "/" + t)) {
                LinkedHashMap<String, Object> st = state(t);
                st.put("budget_hit", 0);
                res.stops.add(new Rec(name, 0, TARGETS[t], st));
            }
        }

        RunResult go(int[] checkpoints, int batch, int maxAttempts) {
            int nHoeff = hoeffdingN(eps, alpha);
            int cpi = 0;
            int[] X = new int[batch], Y = new int[batch];
            double[] H = new double[batch], W = new double[batch], PI = new double[batch], ones = new double[batch];
            Arrays.fill(ones, 1.0);
            double[] wt = new double[batch];
            while (attempts < maxAttempts) {
                int k = walks(batch, g, X, Y);
                attempts += batch;
                if (k > 0) {
                    for (int j = 0; j < k; j++) {
                        H[j] = head.get(X[j], Y[j]) > 0 ? 1.0 : 0.0;
                        PI[j] = pi.get(X[j], Y[j]);
                        W[j] = (1.0 / (S.length * PI[j])) / wmax;
                    }
                    for (int j = 0; j < k; j++) {
                        long key = (long) X[j] * kg.nEnt + Y[j];
                        if (seen.contains(key)) { dupStreak++; continue; }
                        dupStreak = 0;
                        seen.add(key);
                        xs.add(X[j]); ys.add(Y[j]); hs.add(H[j] > 0); ps.add(PI[j]);
                        for (int t = 0; t < 3; t++)
                            if (member(t, X[j], Y[j])) { nd[t]++; if (H[j] > 0) hk[t]++; }
                    }
                    for (int t = 0; t < 3; t++) {
                        double s = 0, sh = 0;
                        for (int j = 0; j < k; j++) {
                            wt[j] = W[j] * (member(t, X[j], Y[j]) ? 1 : 0);
                            s += wt[j];
                            sh += wt[j] * H[j];
                        }
                        sw[t] += s;
                        swh[t] += sh;
                        if (!fired.contains("cs/" + t)) cs[t].update(wt, H, k);   // needed only until its stop fires
                    }
                    if (!fired.contains("cs/0")) csWalk.update(ones, H, k);
                    succ += k;
                }
                if (seen.size() >= PAIR_CAP || dupStreak >= DUP_STREAK)
                    for (int t = 0; t < 3; t++) fire("heuristic", t);
                for (int t = 0; t < 3; t++) {
                    if (nd[t] >= nHoeff) fire("hoeffding", t);
                    if (nd[t] >= 10) {
                        double[] wl = wilson(hk[t], nd[t]);
                        if ((wl[1] - wl[0]) / 2 < eps) fire("wilson", t);
                    }
                    double[] iv = cs[t].interval();
                    if (succ > 0 && iv[1] - iv[0] < 2 * eps) fire("cs", t);
                }
                while (cpi < checkpoints.length && succ >= checkpoints[cpi]) {
                    int cp = checkpoints[cpi++];
                    for (int t = 0; t < 3; t++) res.traj.add(new Rec(null, cp, TARGETS[t], state(t)));
                }
            }
            for (int t = 0; t < 3; t++) {
                LinkedHashMap<String, Object> fin = state(t);
                for (String name : new String[]{"heuristic", "hoeffding", "wilson", "cs"})
                    if (!fired.contains(name + "/" + t)) {
                        LinkedHashMap<String, Object> st = new LinkedHashMap<>(fin);
                        st.put("budget_hit", 1);
                        res.stops.add(new Rec(name, 0, TARGETS[t], st));
                    }
                LinkedHashMap<String, Object> st = new LinkedHashMap<>(fin);
                st.put("budget_hit", 0);
                res.stops.add(new Rec("budget", 0, TARGETS[t], st));
            }
            return res;
        }
    }

    /** Sample one rule in steps (ranking-aware stopping, C3), for one target. */
    static final class Incremental {
        final Sampler s;
        final RandomGenerator g;
        final int t;
        final BettingCS cs;
        long attempts = 0, walks = 0;
        double sw = 0, swh = 0;

        Incremental(Sampler s, RandomGenerator g, String target, double alpha) {
            this.s = s; this.g = g;
            this.t = Arrays.asList(TARGETS).indexOf(target);
            this.cs = new BettingCS(alpha);
        }

        void step(int n) {
            int[] X = new int[n], Y = new int[n];
            int k = s.walks(n, g, X, Y);
            attempts += n;
            if (k > 0) {
                double[] W = new double[k], H = new double[k];
                for (int j = 0; j < k; j++) {
                    H[j] = s.head.get(X[j], Y[j]) > 0 ? 1.0 : 0.0;
                    double p = s.pi.get(X[j], Y[j]);
                    W[j] = (1.0 / (s.S.length * p)) / s.wmax * (s.member(t, X[j], Y[j]) ? 1 : 0);
                    sw += W[j];
                    swh += W[j] * H[j];
                }
                walks += k;
                cs.update(W, H, k);
            }
        }

        double snis() { return sw != 0 ? swh / sw : 0.0; }

        double[] interval() { return cs.interval(); }
    }
}
