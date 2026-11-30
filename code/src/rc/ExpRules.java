package rc;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Step 1 (Akanksha): mine rules on train, compute exact confidence (ground truth),
 * pick a stratified study set, and measure the closed-world gap (C4).
 *
 * Output: results/&lt;graph&gt;_rules.csv with one row per study rule:
 *   rule, text, length, supp, body, conf (train), supp_full, body_full, conf_full (all splits),
 *   t_exact (seconds for the exact join), then exact PCA counts and confidences for
 *   train and all splits.
 */
final class ExpRules {
    private ExpRules() {}

    static final double MAX_PATHS = 2e7;   // skip rules whose exact join would not fit in memory
    static final double[] BINS = {0.0, 0.05, 0.2, 0.5, 1.01};
    /** graph -> {max_len, mined facts per relation}. */
    static final Map<String, int[]> CFG = new LinkedHashMap<>();

    static {
        CFG.put("nations", new int[]{3, 300});
        CFG.put("umls", new int[]{3, 200});
        CFG.put("wn18rr", new int[]{3, 200});
        CFG.put("fb15k-237", new int[]{3, 60});
        CFG.put("codex_m", new int[]{3, 100});
        CFG.put("nell995", new int[]{3, 60});
        CFG.put("yago3-10", new int[]{2, 100});
    }

    /** np.digitize(x, BINS) - 1. */
    static int bin(double x) {
        int i = 0;
        while (i < BINS.length && BINS[i] <= x) i++;
        return i - 1;
    }

    static void main(String g, int perStratum, int poolPerLen, int minBody, long seed) {
        KgLoad.Graph G = KgLoad.load(g);
        KG train = G.kg(0), full = G.kg(-1);
        int maxLen = CFG.get(g)[0], spr = CFG.get(g)[1];

        long t0 = System.nanoTime();
        List<Rule> rules = Rules.mine(train, maxLen, spr);
        System.out.printf("[%s] mined %d rules in %.0fs%n", g, rules.size(), Util.secs(t0));

        PyRandom rng = new PyRandom(seed);
        List<Rule> pool = new ArrayList<>();
        for (int L = 1; L <= maxLen; L++) {
            List<Rule> rl = new ArrayList<>();
            for (Rule r : rules) if (r.len() == L) rl.add(r);
            pool.addAll(rng.sample(rl, Math.min(poolPerLen, rl.size())));
        }

        TreeMap<String, List<Rule>> strata = new TreeMap<>();
        List<LinkedHashMap<String, Object>> rows = new ArrayList<>();
        t0 = System.nanoTime();
        int skipped = 0;
        for (Rule rule : pool) {
            if (Rules.nPaths(full, rule.body) > MAX_PATHS) { skipped++; continue; }
            long ts = System.nanoTime();
            long[] sb = Rules.exactConfidence(train, rule);
            double te = Util.secs(ts);
            long s = sb[0], b = sb[1];
            if (b < minBody || s < 2) continue;
            double conf = (double) s / b;
            String k = "L" + rule.len() + "b" + bin(conf);
            List<Rule> st = strata.computeIfAbsent(k, x -> new ArrayList<>());
            if (st.size() >= perStratum) continue;
            st.add(rule);
            long[] f = Rules.exactConfidence(full, rule);
            LinkedHashMap<String, Object> row = new LinkedHashMap<>();
            row.put("rule", rule.enc());
            row.put("text", rule.str(G.rels));
            row.put("length", rule.len());
            row.put("supp", s);
            row.put("body", b);
            row.put("conf", conf);
            row.put("supp_full", f[0]);
            row.put("body_full", f[1]);
            row.put("conf_full", f[1] != 0 ? (double) f[0] / f[1] : 0.0);
            row.put("t_exact", te);
            rows.add(row);
        }
        StringBuilder sum = new StringBuilder();
        for (Map.Entry<String, List<Rule>> e : strata.entrySet())
            sum.append(sum.length() > 0 ? ", " : "").append(e.getKey()).append('=').append(e.getValue().size());
        System.out.printf("[%s] exact confidence for %d candidates in %.0fs; kept %d study rules (%d skipped as too large); strata %s%n",
                g, pool.size(), Util.secs(t0), rows.size(), skipped, sum);
        addPca(rows, train, full);
        Util.writeRows(Util.RES.resolve(g + "_rules.csv"), rows);
        System.out.printf("[%s] PCA confidences added for %d rules%n", g, rows.size());
    }

    /** Exact PCA confidences (train and all splits), class notes fc.pdf. */
    static void addPca(List<? extends Map<String, Object>> rows, KG train, KG full) {
        for (Map<String, Object> r : rows) {
            Rule rule = Rule.dec(r.get("rule").toString());
            for (Object[] kv : new Object[][]{{train, ""}, {full, "_full"}}) {
                long[] e = Rules.exactAll((KG) kv[0], rule);
                String suf = (String) kv[1];
                r.put("body_s" + suf, e[2]);
                r.put("body_o" + suf, e[3]);
                r.put("conf_pcas" + suf, e[2] != 0 ? (double) e[0] / e[2] : 0.0);
                r.put("conf_pcao" + suf, e[3] != 0 ? (double) e[0] / e[3] : 0.0);
            }
        }
    }

    public static void main(String[] args) {
        List<String> gs = args.length > 0 ? Arrays.asList(args) : new ArrayList<>(CFG.keySet());
        for (String g : gs) main(g, 25, 600, 50, 0);
    }
}
