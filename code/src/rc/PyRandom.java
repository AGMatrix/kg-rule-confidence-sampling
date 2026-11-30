package rc;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

/**
 * Bit-exact port of CPython's random.Random (MT19937, int seeding, getrandbits,
 * _randbelow and sample). Rule mining and rule selection used Python's random
 * module, so reproducing it exactly means Java mines the same rules and picks the
 * same study rules as the original Python code, and every exact confidence can be
 * compared number for number.
 */
final class PyRandom {
    private static final int N = 624, M = 397;
    private final int[] mt = new int[N];
    private int mti;

    PyRandom(long seed) {
        long n = Math.abs(seed);
        int[] key;
        if (n == 0) {
            key = new int[]{0};
        } else {
            int words = (64 - Long.numberOfLeadingZeros(n) + 31) / 32;
            key = new int[words];
            for (int i = 0; i < words; i++) key[i] = (int) (n >>> (32 * i));
        }
        initByArray(key);
    }

    private void initGenrand(int s) {
        mt[0] = s;
        for (mti = 1; mti < N; mti++) mt[mti] = 1812433253 * (mt[mti - 1] ^ (mt[mti - 1] >>> 30)) + mti;
    }

    private void initByArray(int[] key) {
        initGenrand(19650218);
        int i = 1, j = 0;
        for (int k = Math.max(N, key.length); k > 0; k--) {
            mt[i] = (mt[i] ^ ((mt[i - 1] ^ (mt[i - 1] >>> 30)) * 1664525)) + key[j] + j;
            i++; j++;
            if (i >= N) { mt[0] = mt[N - 1]; i = 1; }
            if (j >= key.length) j = 0;
        }
        for (int k = N - 1; k > 0; k--) {
            mt[i] = (mt[i] ^ ((mt[i - 1] ^ (mt[i - 1] >>> 30)) * 1566083941)) - i;
            i++;
            if (i >= N) { mt[0] = mt[N - 1]; i = 1; }
        }
        mt[0] = 0x80000000;
        mti = N;
    }

    private static int mag(int y) { return (y & 1) == 0 ? 0 : 0x9908b0df; }

    long nextU32() {
        if (mti >= N) {
            int kk, y;
            for (kk = 0; kk < N - M; kk++) {
                y = (mt[kk] & 0x80000000) | (mt[kk + 1] & 0x7fffffff);
                mt[kk] = mt[kk + M] ^ (y >>> 1) ^ mag(y);
            }
            for (; kk < N - 1; kk++) {
                y = (mt[kk] & 0x80000000) | (mt[kk + 1] & 0x7fffffff);
                mt[kk] = mt[kk + (M - N)] ^ (y >>> 1) ^ mag(y);
            }
            y = (mt[N - 1] & 0x80000000) | (mt[0] & 0x7fffffff);
            mt[N - 1] = mt[M - 1] ^ (y >>> 1) ^ mag(y);
            mti = 0;
        }
        int y = mt[mti++];
        y ^= (y >>> 11);
        y ^= (y << 7) & 0x9d2c5680;
        y ^= (y << 15) & 0xefc60000;
        y ^= (y >>> 18);
        return y & 0xffffffffL;
    }

    /** getrandbits(k) for 0 <= k <= 32. */
    long getrandbits(int k) {
        if (k == 0) return 0;
        return nextU32() >>> (32 - k);
    }

    /** _randbelow_with_getrandbits(n), n > 0. */
    int randbelow(int n) {
        int k = 32 - Integer.numberOfLeadingZeros(n);
        long r = getrandbits(k);
        while (r >= n) r = getrandbits(k);
        return (int) r;
    }

    /** Indices chosen by random.sample(population_of_size_n, k), in selection order. */
    int[] sampleIndices(int n, int k) {
        if (k < 0 || k > n) throw new IllegalArgumentException("Sample larger than population or is negative");
        int[] result = new int[k];
        double setsize = 21;
        if (k > 5) setsize += Math.pow(4, Math.ceil(Math.log(k * 3.0) / Math.log(4)));
        if (n <= setsize) {
            int[] pool = new int[n];
            for (int i = 0; i < n; i++) pool[i] = i;
            for (int i = 0; i < k; i++) {
                int j = randbelow(n - i);
                result[i] = pool[j];
                pool[j] = pool[n - i - 1];
            }
        } else {
            HashSet<Integer> selected = new HashSet<>();
            for (int i = 0; i < k; i++) {
                int j = randbelow(n);
                while (selected.contains(j)) j = randbelow(n);
                selected.add(j);
                result[i] = j;
            }
        }
        return result;
    }

    <T> List<T> sample(List<T> population, int k) {
        int[] ix = sampleIndices(population.size(), k);
        List<T> out = new ArrayList<>(k);
        for (int i : ix) out.add(population.get(i));
        return out;
    }
}
