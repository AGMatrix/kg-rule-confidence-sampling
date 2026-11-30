package rc;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;

/**
 * Check the selection probabilities pi(x,y) used by the Horvitz-Thompson estimator.
 *
 * pi(x,y) is the probability that one sampler attempt ends in body pair (x,y). It plays
 * the role of the query cost / ComputeProbability in the class notes (est.pdf): each
 * walk step picks one of |Refine(.)| = deg candidates, so a path has probability
 * prod 1/deg, and pi(x,y) sums that over all OI paths x ~&gt; y.
 *
 * For random rules we run many walks and compare
 *   1. sum of pi          vs. the observed share of successful attempts
 *   2. pi(x,y) per pair   vs. the observed frequency of (x,y) (total variation distance)
 * pi is right if the TV distance matches the noise floor, i.e. the TV of a sample drawn
 * from pi itself with the same number of walks (ratio close to 1).
 *
 * usage: java rc.CheckPi nations [n_rules] [walks]
 */
final class CheckPi {
    private CheckPi() {}

    static void check(String g, int nRules, int walks, long seed) {
        KgLoad.Graph G = KgLoad.load(g);
        KG kg = G.kg(0);
        List<Rule> rules = Rules.mine(kg, 3, 50);
        SplittableRandom rng = new SplittableRandom(seed);
        int k = Math.min(nRules, rules.size());
        int[] perm = new int[rules.size()];
        for (int i = 0; i < perm.length; i++) perm[i] = i;
        for (int i = 0; i < k; i++) {
            int j = i + rng.nextInt(perm.length - i);
            int tmp = perm[i]; perm[i] = perm[j]; perm[j] = tmp;
        }
        double worstTv = 0, worstRate = 0;
        double[] ratios = new double[2 * k];
        int nr = 0;
        int[] X = new int[walks], Y = new int[walks];
        for (int q = 0; q < k; q++) {
            Rule rule = rules.get(perm[q]);
            for (String start : new String[]{"entity", "edge"}) {
                Sampler s = new Sampler(kg, rule, start);
                int ok = s.walks(walks, rng, X, Y);
                double rate = (double) ok / walks;
                Csr pi = s.pi;
                // pi's entries, keyed x*n + y (CSR order = sorted keys)
                int nnz = pi.nnz();
                long[] keys = new long[nnz];
                double[] pv = new double[nnz];
                for (int i = 0, w = 0; i < pi.rows; i++)
                    for (int p = pi.ptr[i]; p < pi.ptr[i + 1]; p++, w++) { keys[w] = (long) i * pi.cols + pi.idx[p]; pv[w] = pi.val[p]; }
                Map<Long, Integer> obs = new HashMap<>();
                for (int j = 0; j < ok; j++) obs.merge((long) X[j] * pi.cols + Y[j], 1, Integer::sum);
                double[] freq = new double[nnz];
                long missing = 0, missingPairs = 0;
                for (Map.Entry<Long, Integer> e : obs.entrySet()) {
                    int pos = Arrays.binarySearch(keys, e.getKey());
                    if (pos < 0) { missing += e.getValue(); missingPairs++; }     // walk ended in a pair with pi = 0
                    else freq[pos] = (double) e.getValue() / walks;
                }
                double tv = 0, sumPi = 0;
                for (int i = 0; i < nnz; i++) { tv += Math.abs(freq[i] - pv[i]); sumPi += pv[i]; }
                tv = 0.5 * (tv + (double) missing / walks);
                // noise floor: TV of a sample drawn from pi itself with the same number of walks
                double[] cum = new double[nnz + 1];
                double tot = sumPi + Math.max(0.0, 1 - sumPi), acc = 0;
                for (int i = 0; i < nnz; i++) { acc += pv[i] / tot; cum[i] = acc; }
                cum[nnz] = 1.0;
                int[] sim = new int[nnz + 1];
                for (int j = 0; j < walks; j++) {
                    double u = rng.nextDouble();
                    int pos = Arrays.binarySearch(cum, u);
                    if (pos < 0) pos = -pos - 1;
                    sim[Math.min(pos, nnz)]++;
                }
                double noise = 0;
                for (int i = 0; i < nnz; i++) noise += Math.abs((double) sim[i] / walks - pv[i]);
                noise *= 0.5;
                worstTv = Math.max(worstTv, tv);
                ratios[nr++] = tv / Math.max(noise, 1e-12);
                worstRate = Math.max(worstRate, Math.abs(sumPi - rate));
                if (missing > 0) System.out.printf("  ERROR %s: %d sampled pairs have pi = 0%n", start, missingPairs);
            }
        }
        double mx = 0;
        for (int i = 0; i < nr; i++) mx = Math.max(mx, ratios[i]);
        System.out.printf("%s: %d rules x 2 starts, %d walks each | max |sum pi - success rate| = %.4f | " +
                        "max TV distance = %.4f | TV / noise floor: median %.2f, max %.2f%n",
                g, k, walks, worstRate, worstTv, Util.median(Arrays.copyOf(ratios, nr)), mx);
    }

    public static void main(String[] args) {
        String g = args.length > 0 ? args[0] : "nations";
        int n = args.length > 1 ? Integer.parseInt(args[1]) : 30;
        int w = args.length > 2 ? Integer.parseInt(args[2]) : 200_000;
        check(g, n, w, 0);
    }
}
