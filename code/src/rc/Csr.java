package rc;

import java.util.Arrays;

/**
 * Compressed sparse row matrix with double values and sorted column indices
 * (replaces scipy.sparse.csr_matrix). Only the operations the project needs.
 */
final class Csr {
    final int rows, cols;
    final int[] ptr, idx;
    final double[] val;

    Csr(int rows, int cols, int[] ptr, int[] idx, double[] val) {
        this.rows = rows; this.cols = cols; this.ptr = ptr; this.idx = idx; this.val = val;
    }

    static Csr empty(int rows, int cols) {
        return new Csr(rows, cols, new int[rows + 1], new int[0], new double[0]);
    }

    /** Build from n coordinates; duplicates are summed and columns sorted (as scipy does). */
    static Csr fromCoo(int rows, int cols, int[] r, int[] c, double[] v, int n) {
        // counting sort by column, then stable bucket into rows -> sorted columns in every row
        int[] cp = new int[cols + 1];
        for (int k = 0; k < n; k++) cp[c[k] + 1]++;
        for (int j = 0; j < cols; j++) cp[j + 1] += cp[j];
        int[] byCol = new int[n];
        int[] pos = Arrays.copyOf(cp, cols);
        for (int k = 0; k < n; k++) byCol[pos[c[k]]++] = k;
        int[] ptr = new int[rows + 1];
        for (int k = 0; k < n; k++) ptr[r[k] + 1]++;
        for (int i = 0; i < rows; i++) ptr[i + 1] += ptr[i];
        int[] idx = new int[n];
        double[] val = new double[n];
        int[] rp = Arrays.copyOf(ptr, rows);
        for (int q = 0; q < n; q++) {
            int k = byCol[q];
            int p = rp[r[k]]++;
            idx[p] = c[k];
            val[p] = v == null ? 1.0 : v[k];
        }
        // sum duplicates
        int[] nptr = new int[rows + 1];
        int w = 0;
        for (int i = 0; i < rows; i++) {
            int start = w;
            for (int p = ptr[i]; p < ptr[i + 1]; p++) {
                if (w > start && idx[w - 1] == idx[p]) val[w - 1] += val[p];
                else { idx[w] = idx[p]; val[w] = val[p]; w++; }
            }
            nptr[i + 1] = w;
        }
        return new Csr(rows, cols, nptr, Arrays.copyOf(idx, w), Arrays.copyOf(val, w));
    }

    int nnz() { return ptr[rows]; }

    int rowNnz(int i) { return ptr[i + 1] - ptr[i]; }

    int maxRowNnz() {
        int m = 0;
        for (int i = 0; i < rows; i++) m = Math.max(m, rowNnz(i));
        return m;
    }

    double get(int i, int j) {
        int p = Arrays.binarySearch(idx, ptr[i], ptr[i + 1], j);
        return p >= 0 ? val[p] : 0.0;
    }

    Csr withValues(double v) {
        double[] nv = new double[val.length];
        Arrays.fill(nv, v);
        return new Csr(rows, cols, ptr, idx, nv);
    }

    Csr transpose() {
        int n = nnz();
        int[] tp = new int[cols + 1];
        for (int k = 0; k < n; k++) tp[idx[k] + 1]++;
        for (int j = 0; j < cols; j++) tp[j + 1] += tp[j];
        int[] ti = new int[n];
        double[] tv = new double[n];
        int[] pos = Arrays.copyOf(tp, cols);
        for (int i = 0; i < rows; i++)
            for (int p = ptr[i]; p < ptr[i + 1]; p++) {
                int q = pos[idx[p]]++;
                ti[q] = i;
                tv[q] = val[p];
            }
        return new Csr(cols, rows, tp, ti, tv);
    }

    /** this @ b (Gustavson's algorithm). */
    Csr mul(Csr b) {
        if (cols != b.rows) throw new IllegalArgumentException("shape mismatch");
        double[] acc = new double[b.cols];
        int[] mark = new int[b.cols];
        Arrays.fill(mark, -1);
        int[] list = new int[b.cols];
        int[] nptr = new int[rows + 1];
        IntList oi = new IntList();
        DoubleList ov = new DoubleList();
        for (int i = 0; i < rows; i++) {
            int len = 0;
            for (int p = ptr[i]; p < ptr[i + 1]; p++) {
                int k = idx[p];
                double a = val[p];
                for (int q = b.ptr[k]; q < b.ptr[k + 1]; q++) {
                    int j = b.idx[q];
                    if (mark[j] != i) { mark[j] = i; acc[j] = a * b.val[q]; list[len++] = j; }
                    else acc[j] += a * b.val[q];
                }
            }
            Arrays.sort(list, 0, len);
            for (int t = 0; t < len; t++) { oi.add(list[t]); ov.add(acc[list[t]]); }
            nptr[i + 1] = oi.size();
        }
        return new Csr(rows, b.cols, nptr, oi.toArray(), ov.toArray());
    }

    /** this + alpha * b. */
    Csr add(Csr b, double alpha) {
        int[] nptr = new int[rows + 1];
        IntList oi = new IntList();
        DoubleList ov = new DoubleList();
        for (int i = 0; i < rows; i++) {
            int p = ptr[i], pe = ptr[i + 1], q = b.ptr[i], qe = b.ptr[i + 1];
            while (p < pe || q < qe) {
                if (q >= qe || (p < pe && idx[p] < b.idx[q])) { oi.add(idx[p]); ov.add(val[p]); p++; }
                else if (p >= pe || b.idx[q] < idx[p]) { oi.add(b.idx[q]); ov.add(alpha * b.val[q]); q++; }
                else { oi.add(idx[p]); ov.add(val[p] + alpha * b.val[q]); p++; q++; }
            }
            nptr[i + 1] = oi.size();
        }
        return new Csr(rows, cols, nptr, oi.toArray(), ov.toArray());
    }

    /** this + diag(d). */
    Csr addDiag(double[] d) {
        int n = rows;
        int[] r = new int[n], c = new int[n];
        for (int i = 0; i < n; i++) { r[i] = i; c[i] = i; }
        return add(fromCoo(rows, cols, r, c, d, n), 1.0);
    }

    /** diag(d) @ this. */
    Csr rowScale(double[] d) {
        double[] nv = new double[val.length];
        for (int i = 0; i < rows; i++)
            for (int p = ptr[i]; p < ptr[i + 1]; p++) nv[p] = val[p] * d[i];
        return new Csr(rows, cols, ptr, idx, nv);
    }

    /** this @ diag(d). */
    Csr colScale(double[] d) {
        double[] nv = new double[val.length];
        for (int p = 0; p < val.length; p++) nv[p] = val[p] * d[idx[p]];
        return new Csr(rows, cols, ptr, idx, nv);
    }

    Csr scale(double s) {
        double[] nv = new double[val.length];
        for (int p = 0; p < val.length; p++) nv[p] = val[p] * s;
        return new Csr(rows, cols, ptr, idx, nv);
    }

    /** Element-wise product. */
    Csr hadamard(Csr b) {
        int[] nptr = new int[rows + 1];
        IntList oi = new IntList();
        DoubleList ov = new DoubleList();
        for (int i = 0; i < rows; i++) {
            int p = ptr[i], pe = ptr[i + 1], q = b.ptr[i], qe = b.ptr[i + 1];
            while (p < pe && q < qe) {
                if (idx[p] < b.idx[q]) p++;
                else if (b.idx[q] < idx[p]) q++;
                else { oi.add(idx[p]); ov.add(val[p] * b.val[q]); p++; q++; }
            }
            nptr[i + 1] = oi.size();
        }
        return new Csr(rows, cols, nptr, oi.toArray(), ov.toArray());
    }

    double[] diagonal() {
        double[] d = new double[Math.min(rows, cols)];
        for (int i = 0; i < d.length; i++) d[i] = get(i, i);
        return d;
    }

    /** diag(a @ b) without forming the product. */
    static double[] diagOfProduct(Csr a, Csr b) {
        double[] d = new double[Math.min(a.rows, b.cols)];
        for (int i = 0; i < d.length; i++) {
            double s = 0;
            for (int p = a.ptr[i]; p < a.ptr[i + 1]; p++) s += a.val[p] * b.get(a.idx[p], i);
            d[i] = s;
        }
        return d;
    }

    /** Drop diagonal entries. */
    Csr noDiag() {
        return filter(Double.NEGATIVE_INFINITY, false, 1.0, true);
    }

    /**
     * Keep entries with value > thr (and off the diagonal if offDiag);
     * pattern=true sets kept values to 1, otherwise multiplies them by scale.
     */
    Csr filter(double thr, boolean pattern, double scale, boolean offDiag) {
        int[] nptr = new int[rows + 1];
        IntList oi = new IntList();
        DoubleList ov = new DoubleList();
        for (int i = 0; i < rows; i++) {
            for (int p = ptr[i]; p < ptr[i + 1]; p++) {
                if (offDiag && idx[p] == i) continue;
                if (!(val[p] > thr)) continue;
                oi.add(idx[p]);
                ov.add(pattern ? 1.0 : val[p] * scale);
            }
            nptr[i + 1] = oi.size();
        }
        return new Csr(rows, cols, nptr, oi.toArray(), ov.toArray());
    }

    double[] mulVec(double[] v) {
        double[] out = new double[rows];
        for (int i = 0; i < rows; i++) {
            double s = 0;
            for (int p = ptr[i]; p < ptr[i + 1]; p++) s += val[p] * v[idx[p]];
            out[i] = s;
        }
        return out;
    }

    boolean[] rowHasEntry() {
        boolean[] b = new boolean[rows];
        for (int i = 0; i < rows; i++) b[i] = ptr[i + 1] > ptr[i];
        return b;
    }

    boolean[] colHasEntry() {
        boolean[] b = new boolean[cols];
        for (int p = 0; p < nnz(); p++) b[idx[p]] = true;
        return b;
    }
}
