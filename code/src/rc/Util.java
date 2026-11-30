package rc;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/** Growable int array. */
final class IntList {
    int[] a = new int[16];
    int n;

    void add(int v) {
        if (n == a.length) a = Arrays.copyOf(a, n * 2);
        a[n++] = v;
    }

    int get(int i) { return a[i]; }
    int size() { return n; }
    int[] toArray() { return Arrays.copyOf(a, n); }
}

/** Growable double array. */
final class DoubleList {
    double[] a = new double[16];
    int n;

    void add(double v) {
        if (n == a.length) a = Arrays.copyOf(a, n * 2);
        a[n++] = v;
    }

    double get(int i) { return a[i]; }
    int size() { return n; }
    double[] toArray() { return Arrays.copyOf(a, n); }
}

/** Paths, CSV I/O and Python-compatible number formatting. */
final class Util {
    private Util() {}

    /** code/ directory: the parent of build/ (class files) or the working directory. */
    static final Path CODE = locateCode();
    static final Path ROOT = CODE.toAbsolutePath().getParent();
    /** Output directory; override with -Drc.results=DIR. */
    static final Path RES = System.getProperty("rc.results") != null
            ? Paths.get(System.getProperty("rc.results")).toAbsolutePath() : CODE.resolve("results");
    static final Path CACHE = CODE.resolve("cache");

    private static Path locateCode() {
        String p = System.getProperty("rc.code");
        if (p != null) return Paths.get(p).toAbsolutePath();
        Path cwd = Paths.get("").toAbsolutePath();
        if (Files.exists(cwd.resolve("src").resolve("rc"))) return cwd;
        if (Files.exists(cwd.resolve("code").resolve("src"))) return cwd.resolve("code");
        return cwd;
    }

    static final List<String> GRAPHS =
            List.of("nations", "umls", "wn18rr", "fb15k-237", "codex_m", "nell995", "yago3-10");

    /** Python repr() of a float, so CSVs look the same as the ones the Python code wrote. */
    static String py(double d) {
        if (Double.isNaN(d)) return "nan";
        if (Double.isInfinite(d)) return d > 0 ? "inf" : "-inf";
        if (d == 0) return (1 / d < 0) ? "-0.0" : "0.0";
        BigDecimal bd = new BigDecimal(Double.toString(d)).stripTrailingZeros();
        String digits = bd.unscaledValue().abs().toString();
        int exp = digits.length() - 1 - bd.scale();
        if (exp >= -4 && exp < 16) {
            String s = bd.toPlainString();
            return s.contains(".") ? s : s + ".0";
        }
        String mant = digits.length() > 1 ? digits.charAt(0) + "." + digits.substring(1) : digits;
        String e = String.format("%s%02d", exp < 0 ? "-" : "+", Math.abs(exp));
        return (d < 0 ? "-" : "") + mant + "e" + e;
    }

    static String fmt(Object v) {
        if (v == null) return "";
        if (v instanceof Double) return py((Double) v);
        if (v instanceof Float) return py((Float) v);
        if (v instanceof Boolean) return ((Boolean) v) ? "True" : "False";
        return v.toString();
    }

    static String quote(String s) {
        if (s.indexOf(',') >= 0 || s.indexOf('"') >= 0 || s.indexOf('\n') >= 0 || s.indexOf('\r') >= 0)
            return "\"" + s.replace("\"", "\"\"") + "\"";
        return s;
    }

    static String csvLine(List<?> fields) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < fields.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(quote(fmt(fields.get(i))));
        }
        return sb.append("\r\n").toString();
    }

    /** Write rows like csv.DictWriter with fieldnames = union of keys in first-seen order. */
    static void writeRows(Path path, List<? extends Map<String, ?>> rows) {
        LinkedHashSet<String> keys = new LinkedHashSet<>();
        for (Map<String, ?> r : rows) keys.addAll(r.keySet());
        try {
            Files.createDirectories(path.getParent());
            try (BufferedWriter w = Files.newBufferedWriter(path, StandardCharsets.UTF_8)) {
                w.write(csvLine(new ArrayList<>(keys)));
                for (Map<String, ?> r : rows) {
                    List<Object> f = new ArrayList<>();
                    for (String k : keys) f.add(r.get(k));
                    w.write(csvLine(f));
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Parse one CSV record (RFC 4180 quoting); returns null at end of input. */
    static List<String> readRecord(BufferedReader br) throws IOException {
        String line = br.readLine();
        if (line == null) return null;
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean inQ = false;
        while (true) {
            for (int i = 0; i < line.length(); i++) {
                char ch = line.charAt(i);
                if (inQ) {
                    if (ch == '"') {
                        if (i + 1 < line.length() && line.charAt(i + 1) == '"') { cur.append('"'); i++; }
                        else inQ = false;
                    } else cur.append(ch);
                } else if (ch == '"') inQ = true;
                else if (ch == ',') { out.add(cur.toString()); cur.setLength(0); }
                else cur.append(ch);
            }
            if (!inQ) break;
            cur.append('\n');
            line = br.readLine();
            if (line == null) break;
        }
        out.add(cur.toString());
        return out;
    }

    static List<LinkedHashMap<String, String>> readRows(Path path) {
        List<LinkedHashMap<String, String>> rows = new ArrayList<>();
        try (BufferedReader br = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            List<String> head = readRecord(br);
            List<String> rec;
            while ((rec = readRecord(br)) != null) {
                if (rec.size() == 1 && rec.get(0).isEmpty()) continue;
                LinkedHashMap<String, String> m = new LinkedHashMap<>();
                for (int i = 0; i < head.size(); i++) m.put(head.get(i), i < rec.size() ? rec.get(i) : "");
                rows.add(m);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return rows;
    }

    static double secs(long t0) { return (System.nanoTime() - t0) / 1e9; }

    static double median(double[] v) {
        double[] s = v.clone();
        Arrays.sort(s);
        int n = s.length;
        return n % 2 == 1 ? s[n / 2] : (s[n / 2 - 1] + s[n / 2]) / 2;
    }
}
