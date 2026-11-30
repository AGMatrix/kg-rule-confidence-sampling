package rc;

import java.util.Arrays;

/**
 * Cyclic path rule h(X,Y) &lt;= b1(X,A1), ..., bn(A_{n-1},Y).
 * Each body atom is encoded as 2*rel + inv (inv = 1: the atom is read backwards,
 * b(A_i, A_{i-1})), which is also its index in KG.adj. Ordering matches Python's
 * ordering of the tuples (head, ((rel, inv), ...)).
 */
final class Rule implements Comparable<Rule> {
    final int head;
    final int[] body;
    private final int hash;

    Rule(int head, int[] body) {
        this.head = head;
        this.body = body;
        this.hash = 31 * head + Arrays.hashCode(body);
    }

    int len() { return body.length; }

    static int rel(int atom) { return atom >> 1; }

    static int inv(int atom) { return atom & 1; }

    @Override public boolean equals(Object o) {
        return o instanceof Rule && ((Rule) o).head == head && Arrays.equals(((Rule) o).body, body);
    }

    @Override public int hashCode() { return hash; }

    @Override public int compareTo(Rule o) {
        if (head != o.head) return Integer.compare(head, o.head);
        return Arrays.compare(body, o.body);
    }

    /** "head|rel:inv,rel:inv" as in the results CSVs. */
    String enc() {
        StringBuilder sb = new StringBuilder().append(head).append('|');
        for (int i = 0; i < body.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(rel(body[i])).append(':').append(inv(body[i]));
        }
        return sb.toString();
    }

    static Rule dec(String s) {
        String[] hb = s.split("\\|");
        String[] at = hb[1].split(",");
        int[] body = new int[at.length];
        for (int i = 0; i < at.length; i++) {
            String[] ri = at[i].split(":");
            body[i] = 2 * Integer.parseInt(ri[0]) + Integer.parseInt(ri[1]);
        }
        return new Rule(Integer.parseInt(hb[0]), body);
    }

    String str(String[] relNames) {
        int n = body.length;
        String[] vars = new String[n + 1];
        vars[0] = "X";
        for (int i = 1; i < n; i++) vars[i] = "A" + i;
        vars[n] = "Y";
        StringBuilder sb = new StringBuilder(relNames[head]).append("(X,Y) <= ");
        for (int i = 0; i < n; i++) {
            if (i > 0) sb.append(", ");
            String a = vars[i], b = vars[i + 1];
            sb.append(relNames[rel(body[i])]).append('(')
              .append(inv(body[i]) == 1 ? b + "," + a : a + "," + b).append(')');
        }
        return sb.toString();
    }
}
