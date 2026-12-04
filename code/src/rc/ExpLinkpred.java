package rc;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.TreeMap;

/**
 * Step 3: downstream link prediction (RQ3, RQ4, C3), following the class notes on
 * fact-checking evaluation (fce.pdf):
 *   tail query p(s,?o) is scored with PCA confidence ConfS, head query p(?s,o) with ConfO;
 *   filtered setting: other true facts of train/valid/test are not negatives;
 *   realistic ranks for ties: r = (2 r_&gt; + r_=) / 2 with r_&gt; starting at 1;
 *   metrics MR, MRR, H@1/3/10 and AMR (adjusted mean rank, uses totals).
 * Several rules predicting the same candidate are combined by max aggregation
 * (sorted confidence lists compared lexicographically, as in AnyBURL).
 *
 * Prediction rules: per head relation, the TOP_K rules generated most often by
 * bottom-up mining. Confidence variants:
 *   exact       exact join on train
 *   naive_heur  paper-style sampler (entity start), naive estimate, heuristic stop
 *   hoeffding   same sampler, naive estimate at the class's Hoeffding n (est.pdf)
 *   ht_heur     same run as naive_heur, Horvitz-Thompson estimate (C1)
 *   snis_cs     edge-start sampler, importance-weighted estimate, CS stop (C2)
 *   snis_rank   same, ranking-aware stopping among rules of one relation (C3)
 * The course embedding (TransE) ranks/totals are scored with the same metrics.
 * Output: results/&lt;g&gt;_linkpred.csv
 */
final class ExpLinkpred {
    private ExpLinkpred() {}

    static final int TOP_K = 20;
    static final double EPS = 0.05;
    static final int MAX_TEST = 2000;

    static TreeMap<Integer, List<Rule>> predictRules(KG train, int maxLen, int spr) {
        Map<Rule, Integer> counts = Rules.mineCounts(train, maxLen, spr);
        TreeMap<Integer, List<Rule>> byHead = new TreeMap<>();
        for (Rule r : counts.keySet()) byHead.computeIfAbsent(r.head, k -> new ArrayList<>()).add(r);
        for (List<Rule> l : byHead.values()) {
            l.sort((a, b) -> {
                int c = Integer.compare(counts.get(b), counts.get(a));
                return c != 0 ? c : a.compareTo(b);
            });
            if (l.size() > TOP_K) l.subList(TOP_K, l.size()).clear();
        }
        return byHead;
    }

    /**
     * C3: sample the rules of one relation in rounds; a rule stops when its interval
     * is narrower than 2*EPS, separated from every other rule's interval, or out of budget.
     * Returns the estimates and the total attempts.
     */
    static double[] rankingAware(List<Sampler> samplers, SplittableRandom rng, String target, long[] attemptsOut) {
        int budget = 20000, step = 50;
        List<Sampler.Incremental> inc = new ArrayList<>();
        for (Sampler s : samplers) inc.add(new Sampler.Incremental(s, rng, target, 0.05));
        List<Integer> active = new ArrayList<>();
        for (int i = 0; i < inc.size(); i++) active.add(i);
        while (!active.isEmpty()) {
            for (int i : active) inc.get(i).step(step);
            double[][] iv = new double[inc.size()][];
            for (int i = 0; i < inc.size(); i++) iv[i] = inc.get(i).interval();
            List<Integer> nxt = new ArrayList<>();
            for (int i : active) {
                double lo = iv[i][0], hi = iv[i][1];
                boolean sep = true;
                for (int j = 0; j < inc.size(); j++)
                    if (j != i && !(hi < iv[j][0] || lo > iv[j][1])) { sep = false; break; }
                if (!(hi - lo < 2 * EPS || sep || inc.get(i).attempts >= budget)) nxt.add(i);
            }
            active = nxt;
        }
        double[] est = new double[inc.size()];
        long att = 0;
        for (int i = 0; i < inc.size(); i++) { est[i] = inc.get(i).snis(); att += inc.get(i).attempts; }
        attemptsOut[0] += att;
        return est;
    }

    static LinkedHashMap<String, Object> metrics(double[] r, double[] t) {
        int n = r.length;
        double mr = 0, mrr = 0, h1 = 0, h3 = 0, h10 = 0, amr = 0;
        for (int i = 0; i < n; i++) {
            mr += r[i]; mrr += 1 / r[i];
            if (r[i] <= 1) h1++;
            if (r[i] <= 3) h3++;
            if (r[i] <= 10) h10++;
            double half = (t[i] + 1) / 2;
            amr += (half - (r[i] - 1)) / Math.max(half, r[i] - 1);
        }
        LinkedHashMap<String, Object> m = new LinkedHashMap<>();
        m.put("mr", mr / n); m.put("mrr", mrr / n); m.put("h1", h1 / n);
        m.put("h3", h3 / n); m.put("h10", h10 / n); m.put("amr", amr / n);
        return m;
    }

    /** Python tuple comparison of descending top-5 confidence lists. */
    static int cmpKey(double[] a, double[] b) {
        int n = Math.min(a.length, b.length);
        for (int i = 0; i < n; i++) if (a[i] != b[i]) return a[i] < b[i] ? -1 : 1;
        return Integer.compare(a.length, b.length);
    }

    static double[] key(DoubleList l) {
        double[] v = l.toArray();
        Arrays.sort(v);
        int k = Math.min(5, v.length);
        double[] out = new double[k];
        for (int i = 0; i < k; i++) out[i] = v[v.length - 1 - i];
        return out;
    }

    /** Context shared by all confidence variants of one graph. */
    static final class Ctx {
        final KG train;
        final int nEnt, nRel;
        final HashSet<Long> known = new HashSet<>();
        final HashMap<Long, Integer> kq = new HashMap<>();    // (q, r, isTail) -> number of known answers
        final Map<Rule, Csr> pairs = new HashMap<>(), pairsT = new HashMap<>();

        Ctx(KG train, KgLoad.Graph G) {
            this.train = train;
            nEnt = G.ents.length;
            nRel = G.rels.length;
            for (int i = 0; i < G.m(); i++) {
                long k = ((long) G.h[i] * nRel + G.r[i]) * nEnt + G.t[i];
                if (known.add(k)) {
                    kq.merge(kqKey(G.h[i], G.r[i], true), 1, Integer::sum);
                    kq.merge(kqKey(G.t[i], G.r[i], false), 1, Integer::sum);
                }
            }
        }

        long kqKey(int q, int r, boolean tail) { return (((long) q * nRel + r) << 1) | (tail ? 1 : 0); }

        boolean isKnown(int h, int r, int t) { return known.contains(((long) h * nRel + r) * nEnt + t); }

        Csr pairs(Rule r) { return pairs.computeIfAbsent(r, x -> Rules.bodyPairs(train, x.body)); }

        Csr pairsT(Rule r) { return pairsT.computeIfAbsent(r, x -> pairs(x).transpose()); }

        /** Frees the cached body pairs of these rules (memory only; results are unchanged). */
        void evict(List<Rule> rules) { for (Rule x : rules) { pairs.remove(x); pairsT.remove(x); } }
    }

    /** Ranks and totals for tail and head queries of every test triple. */
    static double[][][] evaluateAll(Ctx cx, Map<Integer, List<Rule>> rbh, String[] methods,
                                    Map<String, Map<Rule, Double>> cSm, Map<String, Map<Rule, Double>> cOm,
                                    int[][] test) {
        DoubleList[] RK = new DoubleList[methods.length], TT = new DoubleList[methods.length];
        for (int i = 0; i < methods.length; i++) { RK[i] = new DoubleList(); TT[i] = new DoubleList(); }
        LinkedHashMap<Integer, List<int[]>> byRel = new LinkedHashMap<>();
        for (int[] tr : test) byRel.computeIfAbsent(tr[1], k -> new ArrayList<>()).add(new int[]{tr[0], tr[2]});
        int done = 0;
        for (Map.Entry<Integer, List<int[]>> e : byRel.entrySet()) {
            int r = e.getKey();
            List<Rule> rules = rbh.getOrDefault(r, List.of());
            // all confidence variants are scored per relation, so the body pairs of this
            // relation's rules can be freed afterwards
            for (int mi = 0; mi < methods.length; mi++) {
                Map<Rule, Double> confS = cSm.get(methods[mi]), confO = cOm.get(methods[mi]);
                DoubleList ranks = RK[mi], totals = TT[mi];
                List<Object[]> tail = new ArrayList<>(), head = new ArrayList<>();
                for (Rule x : rules) {
                    double cs = confS.getOrDefault(x, 0.0), co = confO.getOrDefault(x, 0.0);
                    if (cs > 0) tail.add(new Object[]{cs, cx.pairs(x)});
                    if (co > 0) head.add(new Object[]{co, cx.pairsT(x)});
                }
                for (int[] ht : e.getValue()) {
                    for (int side = 0; side < 2; side++) {
                        boolean isTail = side == 0;
                        int q = isTail ? ht[0] : ht[1], ans = isTail ? ht[1] : ht[0];
                        HashMap<Integer, DoubleList> cand = new HashMap<>();
                        for (Object[] cm : isTail ? tail : head) {
                            double c = (Double) cm[0];
                            Csr m = (Csr) cm[1];
                            for (int p = m.ptr[q]; p < m.ptr[q + 1]; p++)
                                cand.computeIfAbsent(m.idx[p], k -> new DoubleList()).add(c);
                        }
                        List<double[]> negKeys = new ArrayList<>();
                        for (Map.Entry<Integer, DoubleList> c : cand.entrySet()) {
                            int y = c.getKey();
                            if (y == ans) continue;
                            boolean tru = isTail ? cx.isKnown(q, r, y) : cx.isKnown(y, r, q);
                            if (!tru) negKeys.add(key(c.getValue()));
                        }
                        // negatives = all entities except the answer and other true facts
                        int nKnown = cx.kq.getOrDefault(cx.kqKey(q, r, isTail), 0) - 1;
                        double total = cx.nEnt - 1 - nKnown;
                        double rank;
                        if (cand.containsKey(ans)) {
                            double[] k = key(cand.get(ans));
                            int gt = 0, eq = 0;
                            for (double[] nk : negKeys) {
                                int c = cmpKey(nk, k);
                                if (c > 0) gt++;
                                else if (c == 0) eq++;
                            }
                            rank = (2.0 * (1 + gt) + eq) / 2;
                        } else {          // answer and all unscored negatives tie at the bottom
                            double eq = total - negKeys.size();
                            rank = (2.0 * (1 + negKeys.size()) + eq) / 2;
                        }
                        ranks.add(rank);
                        totals.add(total);
                    }
                }
            }
            cx.evict(rules);
            if (++done % 10 == 0 || done == byRel.size())
                System.out.printf("  evaluated %d/%d relations, heap in use %d MB%n", done, byRel.size(),
                        (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) >> 20);
        }
        double[][][] out = new double[methods.length][][];
        for (int i = 0; i < methods.length; i++) out[i] = new double[][]{RK[i].toArray(), TT[i].toArray()};
        return out;
    }

    /** Saves/loads the sampled confidences so that a failed evaluation does not repeat the sampling. */
    static void saveConf(Path f, List<Rule> all, String[] methods, Map<String, Map<Rule, Double>> cS,
                         Map<String, Map<Rule, Double>> cO, Map<String, Long> cost) {
        StringBuilder sb = new StringBuilder("n_rules," + all.size() + "\n");
        for (String m : methods) {
            sb.append("cost,").append(m).append(',').append(cost.get(m)).append('\n');
            for (int i = 0; i < all.size(); i++) {
                sb.append("S,").append(m).append(',').append(i).append(',').append(cS.get(m).get(all.get(i))).append('\n');
                sb.append("O,").append(m).append(',').append(i).append(',').append(cO.get(m).get(all.get(i))).append('\n');
            }
        }
        try { Files.writeString(f, sb.toString()); } catch (java.io.IOException ex) { throw new RuntimeException(ex); }
    }

    static boolean loadConf(Path f, List<Rule> all, String[] methods, Map<String, Map<Rule, Double>> cS,
                            Map<String, Map<Rule, Double>> cO, Map<String, Long> cost) {
        if (!Files.exists(f)) return false;
        try {
            List<String> lines = Files.readAllLines(f);
            if (lines.isEmpty() || !lines.get(0).equals("n_rules," + all.size())) return false;
            Map<String, Map<Rule, Double>> s2 = new HashMap<>(), o2 = new HashMap<>();
            Map<String, Long> c2 = new HashMap<>();
            for (String m : methods) { s2.put(m, new HashMap<>()); o2.put(m, new HashMap<>()); }
            for (int k = 1; k < lines.size(); k++) {
                String[] q = lines.get(k).split(",");
                if (q[0].equals("cost")) c2.put(q[1], Long.parseLong(q[2]));
                else (q[0].equals("S") ? s2 : o2).get(q[1]).put(all.get(Integer.parseInt(q[2])), Double.parseDouble(q[3]));
            }
            for (String m : methods)
                if (!c2.containsKey(m) || s2.get(m).size() != all.size() || o2.get(m).size() != all.size()) return false;
            for (String m : methods) { cS.put(m, s2.get(m)); cO.put(m, o2.get(m)); cost.put(m, c2.get(m)); }
            return true;
        } catch (RuntimeException | java.io.IOException ex) {
            return false;
        }
    }

    static double nz(Object v) {
        double d = (Double) v;
        return Double.isNaN(d) ? 0.0 : d;
    }

    static void main(String g, long seed) {
        KgLoad.Graph G = KgLoad.load(g);
        KG train = G.kg(0);
        Ctx cx = new Ctx(train, G);
        int maxLen = ExpRules.CFG.get(g)[0], spr = ExpRules.CFG.get(g)[1];
        SplittableRandom rng = new SplittableRandom(seed);
        IntList ti = new IntList();
        for (int i = 0; i < G.m(); i++) if (G.split[i] == 2) ti.add(i);
        int[] testIdx = ti.toArray();
        if (testIdx.length > MAX_TEST) {                 // MAX_TEST without replacement, sorted
            int[] a = testIdx.clone();
            for (int i = 0; i < MAX_TEST; i++) {
                int j = i + rng.nextInt(a.length - i);
                int tmp = a[i]; a[i] = a[j]; a[j] = tmp;
            }
            testIdx = Arrays.copyOf(a, MAX_TEST);
            Arrays.sort(testIdx);
        }
        int[][] test = new int[testIdx.length][];
        for (int i = 0; i < testIdx.length; i++) test[i] = new int[]{G.h[testIdx[i]], G.r[testIdx[i]], G.t[testIdx[i]]};

        long t0 = System.nanoTime();
        TreeMap<Integer, List<Rule>> rbh = predictRules(train, maxLen, spr);
        List<Rule> all = new ArrayList<>();
        for (List<Rule> l : rbh.values()) all.addAll(l);
        System.out.printf("[%s] %d prediction rules (%.0fs)%n", g, all.size(), Util.secs(t0));

        String[] methods = {"exact", "naive_heur", "hoeffding", "ht_heur", "snis_cs", "snis_rank"};
        Map<String, Map<Rule, Double>> cS = new LinkedHashMap<>(), cO = new LinkedHashMap<>();
        Map<String, Long> cost = new LinkedHashMap<>();
        for (String m : methods) { cS.put(m, new HashMap<>()); cO.put(m, new HashMap<>()); cost.put(m, 0L); }
        Path confCache = Util.RES.resolve(g + "_conf_cache.csv");
        boolean cached = loadConf(confCache, all, methods, cS, cO, cost);
        if (cached) System.out.printf("[%s] loaded sampled confidences from %s%n", g, confCache.getFileName());
        if (!cached) {
            for (Rule r : all) {
                long[] e = Rules.exactAll(train, r);
                cS.get("exact").put(r, e[2] != 0 ? (double) e[0] / e[2] : 0.0);
                cO.get("exact").put(r, e[3] != 0 ? (double) e[0] / e[3] : 0.0);
            }
            for (Rule r : all) {
                Sampler.RunResult st = new Sampler(train, r, "entity").run(rng, new int[0]);
                for (String t : new String[]{"pcas", "pcao"}) {
                    Map<String, Map<Rule, Double>> side = t.equals("pcas") ? cS : cO;
                    side.get("naive_heur").put(r, nz(st.stop("heuristic", t).get("naive")));
                    side.get("ht_heur").put(r, nz(st.stop("heuristic", t).get("ht")));
                    side.get("hoeffding").put(r, nz(st.stop("hoeffding", t).get("naive")));
                }
                long a = (Long) st.stop("heuristic", "pcas").get("attempts");
                cost.merge("naive_heur", a, Long::sum);
                cost.merge("ht_heur", a, Long::sum);
                cost.merge("hoeffding", Math.max((Long) st.stop("hoeffding", "pcas").get("attempts"),
                        (Long) st.stop("hoeffding", "pcao").get("attempts")), Long::sum);
                st = new Sampler(train, r, "edge").run(rng, new int[0]);
                cS.get("snis_cs").put(r, nz(st.stop("cs", "pcas").get("snis")));
                cO.get("snis_cs").put(r, nz(st.stop("cs", "pcao").get("snis")));
                cost.merge("snis_cs", Math.max((Long) st.stop("cs", "pcas").get("attempts"),
                        (Long) st.stop("cs", "pcao").get("attempts")), Long::sum);
            }
            long[] wra = {0};
            for (List<Rule> lst : rbh.values()) {
                List<Sampler> sm = new ArrayList<>();
                for (Rule r : lst) sm.add(new Sampler(train, r, "edge"));
                for (String t : new String[]{"pcas", "pcao"}) {
                    double[] est = rankingAware(sm, rng, t, wra);   // separate walks per target, both counted
                    Map<Rule, Double> d = (t.equals("pcas") ? cS : cO).get("snis_rank");
                    for (int i = 0; i < lst.size(); i++) d.put(lst.get(i), est[i]);
                }
            }
            cost.put("snis_rank", wra[0]);
            saveConf(confCache, all, methods, cS, cO, cost);
        }
        System.out.printf("[%s] confidences ready (%.0fs)%n", g, Util.secs(t0));

        List<LinkedHashMap<String, Object>> rows = new ArrayList<>();
        double[][][] RT = evaluateAll(cx, rbh, methods, cS, cO, test);
        for (int mi = 0; mi < methods.length; mi++) {
            String name = methods[mi];
            double[][] rt = RT[mi];
            LinkedHashMap<String, Object> m = metrics(rt[0], rt[1]);
            LinkedHashMap<String, Object> row = new LinkedHashMap<>();
            row.put("graph", g);
            row.put("method", name);
            row.putAll(m);
            row.put("attempts", cost.get(name));
            row.put("n_rules", all.size());
            row.put("n_queries", rt[0].length);
            rows.add(row);
            System.out.printf("[%s] %-11s MRR %.3f MR %.1f AMR %.3f H@10 %.3f attempts %d%n", g, name,
                    m.get("mrr"), m.get("mr"), m.get("amr"), m.get("h10"), cost.get(name));
        }
        double[][] er = KgLoad.loadEmbeddingRanks(g);
        DoubleList R = new DoubleList(), T = new DoubleList();
        for (int side = 0; side < 2; side++)
            for (int i : testIdx) {
                double rk = er[side][i], tot = er[2 + side][i];
                if (Double.isFinite(rk) && Double.isFinite(tot)) { R.add(rk); T.add(tot); }
            }
        if (R.size() > 0) {
            LinkedHashMap<String, Object> m = metrics(R.toArray(), T.toArray());
            LinkedHashMap<String, Object> row = new LinkedHashMap<>();
            row.put("graph", g);
            row.put("method", "TransE (course export)");
            row.putAll(m);
            row.put("attempts", "");
            row.put("n_rules", "");
            row.put("n_queries", R.size());
            rows.add(row);
            System.out.printf("[%s] TransE      MRR %.3f MR %.1f AMR %.3f%n", g, m.get("mrr"), m.get("mr"), m.get("amr"));
        }
        Util.writeRows(Util.RES.resolve(g + "_linkpred.csv"), rows);
    }

    public static void main(String[] args) {
        for (String g : args) main(g, 0);
    }
}