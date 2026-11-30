package rc;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Neo4j cross-check: exact confidence of study rules computed in Cypher (Neo4j 2026,
 * isolated instance in ./neo4j, bolt://127.0.0.1:7688) and compared with the
 * sparse-matrix ground truth in results/&lt;g&gt;_rules.csv.
 *
 * Each rule becomes one Cypher query: the body is a graph pattern over training edges
 * (split = 0), object identity is enforced with node inequalities, DISTINCT (x, y)
 * pairs give the body count, and EXISTS subqueries give the support and the PCA
 * denominators (class notes fc.pdf). Queries run through cypher-shell, so no driver
 * library is needed. Output: results/neo4j_check.csv
 */
final class Neo4jCheck {
    private Neo4jCheck() {}

    static final String BOLT = "bolt://127.0.0.1:7688";
    static final int PER_GRAPH = 30;
    static final int TIMEOUT = 300;

    static String q(String name) { return "`" + name.replace("`", "``") + "`"; }

    static String cypher(Rule rule, String[] rels, String glabel) {
        int n = rule.len();
        String[] vs = new String[n + 1];
        vs[0] = "x";
        for (int i = 1; i < n; i++) vs[i] = "a" + i;
        vs[n] = "y";
        StringBuilder parts = new StringBuilder("(x:" + glabel + ")");
        List<String> conds = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            String e = "[e" + i + ":" + q(rels[Rule.rel(rule.body[i])]) + "]";
            parts.append(Rule.inv(rule.body[i]) == 1 ? "<-" + e + "-(" + vs[i + 1] + ")" : "-" + e + "->(" + vs[i + 1] + ")");
            conds.add("e" + i + ".split = 0");
        }
        for (int i = 0; i < vs.length; i++)
            for (int j = i + 1; j < vs.length; j++) conds.add(vs[i] + " <> " + vs[j]);
        String h = q(rels[rule.head]);
        return "MATCH " + parts + " WHERE " + String.join(" AND ", conds) + " "
                + "WITH DISTINCT x, y "
                + "WITH EXISTS { MATCH (x)-[h:" + h + "]->(y) WHERE h.split = 0 } AS hit, "
                + "EXISTS { MATCH (x)-[h:" + h + "]->() WHERE h.split = 0 } AS ins, "
                + "EXISTS { MATCH ()-[h:" + h + "]->(y) WHERE h.split = 0 } AS ino "
                + "RETURN count(*) AS body, sum(CASE WHEN hit THEN 1 ELSE 0 END) AS supp, "
                + "sum(CASE WHEN ins THEN 1 ELSE 0 END) AS body_s, "
                + "sum(CASE WHEN ino THEN 1 ELSE 0 END) AS body_o";
    }

    static final class Timeout extends Exception {}

    static final Pattern TIME = Pattern.compile("after (\\d+) ms, results consumed after another (\\d+) ms");

    /**
     * Returns {body, supp, body_s, body_o, server ms} (planning + execution as reported
     * by cypher-shell; excludes JVM start-up).
     */
    static long[] runQuery(String text) throws Exception {
        File out = File.createTempFile("cypher", ".out"), err = File.createTempFile("cypher", ".err");
        try {
            Process p = new ProcessBuilder("cypher-shell", "-a", BOLT, "--format", "verbose", text)
                    .redirectOutput(out).redirectError(err).start();
            if (!p.waitFor(TIMEOUT, TimeUnit.SECONDS)) { p.destroyForcibly(); throw new Timeout(); }
            String so = Files.readString(out.toPath(), StandardCharsets.UTF_8);
            if (p.exitValue() != 0) {
                String se = Files.readString(err.toPath(), StandardCharsets.UTF_8).strip();
                throw new RuntimeException(se.substring(0, Math.min(300, se.length())));
            }
            String row = null;
            for (String l : so.split("\n"))
                if (l.startsWith("| ") && l.chars().anyMatch(Character::isDigit)) row = l;
            String[] cells = row.replaceAll("^[| ]+|[| ]+$", "").split("\\|");
            long[] v = new long[5];
            for (int i = 0; i < 4; i++) v[i] = Long.parseLong(cells[i].trim());
            Matcher m = TIME.matcher(so);
            if (m.find()) v[4] = Long.parseLong(m.group(1)) + Long.parseLong(m.group(2));
            return v;
        } finally {
            out.delete();
            err.delete();
        }
    }

    public static void main(String[] args) throws Exception {
        List<String> graphs = args.length > 0 ? Arrays.asList(args)
                : List.of("nations", "umls", "wn18rr", "codex_m", "fb15k-237", "nell995", "yago3-10");
        List<LinkedHashMap<String, Object>> out = new ArrayList<>();
        for (String g : graphs) {
            String[] rels = KgLoad.load(g).rels;
            List<LinkedHashMap<String, String>> rows = Util.readRows(Util.RES.resolve(g + "_rules.csv"));
            List<LinkedHashMap<String, String>> sample = new PyRandom(7).sample(rows, Math.min(PER_GRAPH, rows.size()));
            int ok = 0, bad = 0, timeouts = 0;
            for (LinkedHashMap<String, String> r : sample) {
                Rule rule = Rule.dec(r.get("rule"));
                LinkedHashMap<String, Object> o = new LinkedHashMap<>();
                o.put("graph", g);
                o.put("rule", r.get("rule"));
                o.put("length", r.get("length"));
                long[] v;
                try {
                    v = runQuery(cypher(rule, rels, Neo4jExport.label(g)));
                } catch (Timeout t) {
                    timeouts++;
                    o.put("status", "timeout");
                    o.put("t_cypher", TIMEOUT);
                    o.put("t_sparse", r.get("t_exact"));
                    out.add(o);
                    continue;
                }
                boolean match = v[1] == Long.parseLong(r.get("supp")) && v[0] == Long.parseLong(r.get("body"))
                        && v[2] == Long.parseLong(r.get("body_s")) && v[3] == Long.parseLong(r.get("body_o"));
                if (match) ok++; else bad++;
                o.put("status", match ? "match" : "MISMATCH");
                o.put("body", v[0]);
                o.put("supp", v[1]);
                o.put("body_s", v[2]);
                o.put("body_o", v[3]);
                o.put("body_py", r.get("body"));
                o.put("supp_py", r.get("supp"));
                o.put("t_cypher", v[4] / 1000.0);
                o.put("t_sparse", r.get("t_exact"));
                out.add(o);
            }
            System.out.printf("[%s] Neo4j vs sparse ground truth: %d match, %d mismatch, %d timeout%n", g, ok, bad, timeouts);
        }
        Util.writeRows(Util.RES.resolve("neo4j_check.csv"), out);
    }
}
