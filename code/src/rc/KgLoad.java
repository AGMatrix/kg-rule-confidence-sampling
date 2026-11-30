package rc;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamReader;

/**
 * Load course KG GraphML exports into compact integer triples.
 *
 * Streams straight from KG/KG_Export.zip (no extraction) and caches each graph
 * as code/cache/&lt;name&gt;.jbin: triples (head, relation, tail), split
 * (0 = train, 1 = valid, 2 = test, as stored in the export), entity and relation names.
 * Entity ids are assigned in order of first appearance in the edge list, exactly as
 * the original Python loader did, so rule mining sees the same graph.
 */
final class KgLoad {
    private KgLoad() {}

    /** One loaded graph. */
    static final class Graph {
        final int[] h, r, t;
        final byte[] split;
        final String[] ents, rels;

        Graph(int[] h, int[] r, int[] t, byte[] split, String[] ents, String[] rels) {
            this.h = h; this.r = r; this.t = t; this.split = split; this.ents = ents; this.rels = rels;
        }

        int m() { return h.length; }

        /** Triples with the given split (-1 = all), in file order. */
        KG kg(int which) {
            IntList ix = new IntList();
            for (int i = 0; i < m(); i++) if (which < 0 || split[i] == which) ix.add(i);
            int n = ix.size();
            int[] hh = new int[n], rr = new int[n], tt = new int[n];
            for (int k = 0; k < n; k++) { int i = ix.get(k); hh[k] = h[i]; rr[k] = r[i]; tt[k] = t[i]; }
            return new KG(hh, rr, tt, ents.length, rels.length);
        }
    }

    static Path zip(String name) { return Util.ROOT.resolve("KG").resolve(name); }

    private static XMLStreamReader reader(InputStream in) throws Exception {
        XMLInputFactory f = XMLInputFactory.newInstance();
        f.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        f.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        f.setProperty(XMLInputFactory.IS_COALESCING, true);
        return f.createXMLStreamReader(new BufferedInputStream(in, 1 << 16));
    }

    /**
     * Stream all elements of one GraphML file; calls back for every node and edge
     * with its attributes and its data children (key -> text).
     */
    interface Visitor { void element(boolean isNode, Map<String, String> attrs, Map<String, String> data); }

    static void stream(String zipName, String graph, Visitor v) {
        try (ZipFile z = new ZipFile(zip(zipName).toFile())) {
            ZipEntry e = z.getEntry(graph + "/" + graph + ".graphml");
            if (e == null) throw new IllegalArgumentException("no graph " + graph + " in " + zipName);
            XMLStreamReader x = reader(z.getInputStream(e));
            Map<String, String> attrs = null, data = null;
            boolean isNode = false;
            String key = null;
            StringBuilder text = new StringBuilder();
            while (x.hasNext()) {
                int ev = x.next();
                if (ev == XMLStreamConstants.START_ELEMENT) {
                    String ln = x.getLocalName();
                    if (ln.equals("node") || ln.equals("edge")) {
                        isNode = ln.equals("node");
                        attrs = new HashMap<>();
                        data = new HashMap<>();
                        for (int i = 0; i < x.getAttributeCount(); i++)
                            attrs.put(x.getAttributeLocalName(i), x.getAttributeValue(i));
                    } else if (ln.equals("data") && attrs != null) {
                        key = x.getAttributeValue(null, "key");
                        text.setLength(0);
                    }
                } else if (ev == XMLStreamConstants.CHARACTERS || ev == XMLStreamConstants.CDATA) {
                    if (key != null) text.append(x.getText());
                } else if (ev == XMLStreamConstants.END_ELEMENT) {
                    String ln = x.getLocalName();
                    if (ln.equals("data") && key != null) {
                        data.put(key, text.toString());
                        key = null;
                    } else if ((ln.equals("node") || ln.equals("edge")) && attrs != null) {
                        v.element(isNode, attrs, data);
                        attrs = null;
                    }
                }
            }
            x.close();
        } catch (RuntimeException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new RuntimeException(ex);
        }
    }

    private static Graph parse(String name) {
        Map<String, Integer> entIndex = new HashMap<>(), relIndex = new HashMap<>();
        List<String> entIds = new ArrayList<>(), relNames = new ArrayList<>();
        Map<String, String> desc = new HashMap<>();
        IntList hs = new IntList(), rs = new IntList(), ts = new IntList(), ss = new IntList();
        stream("KG_Export.zip", name, (isNode, a, d) -> {
            if (isNode) {
                String id = a.get("id");
                desc.put(id, d.getOrDefault("description", id));
            } else {
                String lab = a.get("label");
                Integer r = relIndex.get(lab);
                if (r == null) { r = relNames.size(); relIndex.put(lab, r); relNames.add(lab); }
                String s = d.get("split");
                hs.add(ent(entIndex, entIds, a.get("source")));
                rs.add(r);
                ts.add(ent(entIndex, entIds, a.get("target")));
                ss.add(s != null ? Integer.parseInt(s.trim()) : 0);
            }
        });
        String[] names = new String[entIds.size()];
        for (int i = 0; i < names.length; i++) names[i] = desc.getOrDefault(entIds.get(i), entIds.get(i));
        byte[] split = new byte[ss.size()];
        for (int i = 0; i < split.length; i++) split[i] = (byte) ss.get(i);
        return new Graph(hs.toArray(), rs.toArray(), ts.toArray(), split, names, relNames.toArray(new String[0]));
    }

    private static int ent(Map<String, Integer> index, List<String> ids, String id) {
        Integer i = index.get(id);
        if (i == null) { i = ids.size(); index.put(id, i); ids.add(id); }
        return i;
    }

    static Graph load(String name) {
        Path p = Util.CACHE.resolve(name + ".jbin");
        try {
            if (!Files.exists(p)) {
                Graph g = parse(name);
                Files.createDirectories(Util.CACHE);
                Path tmp = Util.CACHE.resolve(name + ".jbin.tmp");
                try (DataOutputStream o = new DataOutputStream(new GZIPOutputStream(Files.newOutputStream(tmp), 1 << 16))) {
                    o.writeInt(g.m());
                    for (int i = 0; i < g.m(); i++) { o.writeInt(g.h[i]); o.writeInt(g.r[i]); o.writeInt(g.t[i]); o.writeByte(g.split[i]); }
                    o.writeInt(g.ents.length);
                    for (String s : g.ents) o.writeUTF(s);
                    o.writeInt(g.rels.length);
                    for (String s : g.rels) o.writeUTF(s);
                }
                Files.move(tmp, p);
                return g;
            }
            try (DataInputStream in = new DataInputStream(new BufferedInputStream(new GZIPInputStream(Files.newInputStream(p), 1 << 16)))) {
                int m = in.readInt();
                int[] h = new int[m], r = new int[m], t = new int[m];
                byte[] s = new byte[m];
                for (int i = 0; i < m; i++) { h[i] = in.readInt(); r[i] = in.readInt(); t[i] = in.readInt(); s[i] = in.readByte(); }
                String[] e = new String[in.readInt()];
                for (int i = 0; i < e.length; i++) e[i] = in.readUTF();
                String[] rl = new String[in.readInt()];
                for (int i = 0; i < rl.length; i++) rl[i] = in.readUTF();
                return new Graph(h, r, t, s, e, rl);
            }
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    /**
     * Embedding-model ranks from KG_Ranks_Export, aligned with load(name)'s triples:
     * rows rank_s, rank_o, total_s, total_o (NaN where the export has no rank).
     * Alignment is by the edge 'id' property, which both exports carry.
     */
    static double[][] loadEmbeddingRanks(String name) {
        Path p = Util.CACHE.resolve(name + "_ranks.jbin");
        try {
            if (!Files.exists(p)) {
                IntList order = new IntList();
                stream("KG_Export.zip", name, (isNode, a, d) -> {
                    if (!isNode) order.add(Integer.parseInt(d.get("id").trim()));
                });
                Map<Integer, double[]> ranks = new HashMap<>();
                String[] keys = {"rank_s", "rank_o", "total_s", "total_o"};
                stream("KG_Ranks_Export.zip", name, (isNode, a, d) -> {
                    if (isNode) return;
                    double[] v = new double[4];
                    for (int k = 0; k < 4; k++) {
                        String s = d.get(keys[k]);
                        v[k] = s == null ? Double.NaN : Double.parseDouble(s.trim());
                    }
                    ranks.put(Integer.parseInt(d.get("id").trim()), v);
                });
                double[][] out = new double[4][order.size()];
                double[] nan = {Double.NaN, Double.NaN, Double.NaN, Double.NaN};
                for (int i = 0; i < order.size(); i++) {
                    double[] v = ranks.getOrDefault(order.get(i), nan);
                    for (int k = 0; k < 4; k++) out[k][i] = v[k];
                }
                Files.createDirectories(Util.CACHE);
                try (DataOutputStream o = new DataOutputStream(new GZIPOutputStream(Files.newOutputStream(p)))) {
                    o.writeInt(order.size());
                    for (int k = 0; k < 4; k++) for (double x : out[k]) o.writeDouble(x);
                }
                return out;
            }
            try (DataInputStream in = new DataInputStream(new BufferedInputStream(new GZIPInputStream(Files.newInputStream(p))))) {
                int n = in.readInt();
                double[][] out = new double[4][n];
                for (int k = 0; k < 4; k++) for (int i = 0; i < n; i++) out[k][i] = in.readDouble();
                return out;
            }
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    public static void main(String[] args) {
        List<String> gs = args.length > 0 ? Arrays.asList(args) : Util.GRAPHS;
        for (String g : gs) {
            Graph G = load(g);
            int[] c = new int[3];
            for (byte s : G.split) c[s]++;
            System.out.printf("%-10s entities=%7d relations=%4d triples=%8d split0/1/2=%d/%d/%d%n",
                    g, G.ents.length, G.rels.length, G.m(), c[0], c[1], c[2]);
        }
    }
}
