package rc;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Step 2 (Vedant + Samuel): run the sampler on every study rule.
 *
 * For each rule x seed x start mode, one sampling run records
 *   results/&lt;g&gt;_traj.csv   estimates/intervals at fixed walk counts (RQ1 error vs samples)
 *   results/&lt;g&gt;_stops.csv  state when each stopping rule fires     (RQ2 coverage + cost)
 * Rules run in parallel; every run has its own seed (1000*rule + seed), so the
 * output does not depend on the number of threads.
 */
final class ExpSampling {
    private ExpSampling() {}

    static final int[] CHECKPOINTS = {20, 50, 100, 200, 500, 1000, 2000, 5000, 10000};
    static final Map<String, String> TRUTH = Map.of("cwa", "conf", "pcas", "conf_pcas", "pcao", "conf_pcao");

    static void main(String g, int seeds, int maxAttempts) throws Exception {
        KgLoad.Graph G = KgLoad.load(g);
        KG train = G.kg(0);
        List<LinkedHashMap<String, String>> rules = Util.readRows(Util.RES.resolve(g + "_rules.csv"));
        long t0 = System.nanoTime();
        int threads = Integer.getInteger("rc.threads", Runtime.getRuntime().availableProcessors());
        ExecutorService ex = Executors.newFixedThreadPool(threads);
        AtomicInteger done = new AtomicInteger();
        List<Future<List<List<LinkedHashMap<String, Object>>>>> fs = new ArrayList<>();
        for (int i = 0; i < rules.size(); i++) {
            final int ri = i;
            fs.add(ex.submit(() -> {
                Map<String, String> r = rules.get(ri);
                Rule rule = Rule.dec(r.get("rule"));
                List<LinkedHashMap<String, Object>> tr = new ArrayList<>(), st = new ArrayList<>();
                for (String mode : new String[]{"entity", "edge"}) {
                    long ts = System.nanoTime();
                    Sampler smp = new Sampler(train, rule, mode);
                    double tSetup = Util.secs(ts);
                    for (int seed = 0; seed < seeds; seed++) {
                        ts = System.nanoTime();
                        Sampler.RunResult res = smp.run(new SplittableRandom(1000L * ri + seed), CHECKPOINTS,
                                0.05, 0.05, 50, maxAttempts);
                        double tRun = Util.secs(ts);
                        LinkedHashMap<String, Object> base = new LinkedHashMap<>();
                        base.put("rule", r.get("rule"));
                        base.put("length", r.get("length"));
                        base.put("body", r.get("body"));
                        base.put("mode", mode);
                        base.put("seed", seed);
                        base.put("wmax", smp.wmax);
                        for (Sampler.Rec c : res.traj) {
                            LinkedHashMap<String, Object> row = new LinkedHashMap<>(base);
                            row.put("target", c.target);
                            row.put("truth", r.get(TRUTH.get(c.target)));
                            row.put("checkpoint", c.checkpoint);
                            row.putAll(c.state);
                            tr.add(row);
                        }
                        for (Sampler.Rec s : res.stops) {
                            LinkedHashMap<String, Object> row = new LinkedHashMap<>(base);
                            row.put("stop", s.name);
                            row.put("target", s.target);
                            row.put("truth", r.get(TRUTH.get(s.target)));
                            row.put("t_run", tRun);
                            row.put("t_setup", tSetup);
                            row.putAll(s.state);
                            st.add(row);
                        }
                    }
                }
                int d = done.incrementAndGet();
                if (d % 25 == 0) System.out.printf("[%s] %d/%d rules, %.0fs%n", g, d, rules.size(), Util.secs(t0));
                return List.of(tr, st);
            }));
        }
        List<LinkedHashMap<String, Object>> trRows = new ArrayList<>(), stRows = new ArrayList<>();
        for (Future<List<List<LinkedHashMap<String, Object>>>> f : fs) {
            List<List<LinkedHashMap<String, Object>>> x = f.get();
            trRows.addAll(x.get(0));
            stRows.addAll(x.get(1));
        }
        ex.shutdown();
        Util.writeRows(Util.RES.resolve(g + "_traj.csv"), trRows);
        Util.writeRows(Util.RES.resolve(g + "_stops.csv"), stRows);
        System.out.printf("[%s] done in %.0fs%n", g, Util.secs(t0));
    }

    public static void main(String[] args) throws Exception {
        List<String> gs = new ArrayList<>();
        int seeds = 3;
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--seeds")) seeds = Integer.parseInt(args[++i]);
            else gs.add(args[i]);
        }
        for (String g : gs) main(g, seeds, 20000);
    }
}
