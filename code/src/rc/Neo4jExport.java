package rc;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Write the course KGs as CSV for neo4j-admin bulk import (one database, one label
 * per graph, relationship type = relation name, property split).
 */
final class Neo4jExport {
    private Neo4jExport() {}

    static final Path OUT = Util.CODE.resolve("neo4j").resolve("import");

    static String label(String g) { return "G_" + g.replace("-", "_"); }

    public static void main(String[] args) throws IOException {
        Files.createDirectories(OUT);
        try (BufferedWriter wn = Files.newBufferedWriter(OUT.resolve("nodes.csv"), StandardCharsets.UTF_8);
             BufferedWriter wr = Files.newBufferedWriter(OUT.resolve("rels.csv"), StandardCharsets.UTF_8)) {
            wn.write(Util.csvLine(List.of("uid:ID", "idx:long", "name", ":LABEL")));
            wr.write(Util.csvLine(List.of(":START_ID", ":END_ID", ":TYPE", "split:int")));
            for (String g : Util.GRAPHS) {
                KgLoad.Graph G = KgLoad.load(g);
                for (int i = 0; i < G.ents.length; i++)
                    wn.write(Util.csvLine(List.of(g + ":" + i, i, G.ents[i], "Entity;" + label(g))));
                for (int i = 0; i < G.m(); i++)
                    wr.write(Util.csvLine(List.of(g + ":" + G.h[i], g + ":" + G.t[i], G.rels[G.r[i]], (int) G.split[i])));
                System.out.println(g + " " + G.ents.length + " " + G.m());
            }
        }
    }
}
