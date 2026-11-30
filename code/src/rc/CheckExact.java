package rc;

import java.util.Arrays;
import java.util.List;

/**
 * M1 check: mine rules on train, compare fast exact confidence with brute force,
 * and print 10 rules for hand checking.
 * usage: java rc.CheckExact nations [max_len] [n_check]
 */
final class CheckExact {
    private CheckExact() {}

    public static void main(String[] args) {
        String name = args.length > 0 ? args[0] : "nations";
        int maxLen = args.length > 1 ? Integer.parseInt(args[1]) : 2;
        int nCheck = args.length > 2 ? Integer.parseInt(args[2]) : 200;
        KgLoad.Graph G = KgLoad.load(name);
        KG train = G.kg(0);

        long t0 = System.nanoTime();
        List<Rule> rules = Rules.mine(train, maxLen, 300);
        System.out.printf("%s: mined %d rules (len<=%d) in %.1fs%n", name, rules.size(), maxLen, Util.secs(t0));

        List<Rule> sample = new PyRandom(1).sample(rules, Math.min(nCheck, rules.size()));
        int bad = 0;
        t0 = System.nanoTime();
        for (Rule r : sample) {
            long[] fast = Rules.exactConfidence(train, r), slow = Rules.bruteForceConfidence(train, r);
            if (!Arrays.equals(fast, slow)) {
                bad++;
                System.out.println("MISMATCH " + r.str(G.rels) + " " + Arrays.toString(fast) + " " + Arrays.toString(slow));
            }
        }
        System.out.printf("checked %d rules against brute force: %d mismatches (%.1fs)%n", sample.size(), bad, Util.secs(t0));

        System.out.println("\n10 rules to check by hand (supp / body = conf):");
        for (Rule r : sample.subList(0, Math.min(10, sample.size()))) {
            long[] sb = Rules.exactConfidence(train, r);
            System.out.printf("  %5d / %5d = %.3f   %s%n", sb[0], sb[1], sb[1] != 0 ? (double) sb[0] / sb[1] : 0.0, r.str(G.rels));
        }
    }
}
