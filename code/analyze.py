"""Step 4: tables (CSV + LaTeX) and figures from results/*.csv.

Outputs in results/:
  summary_stops.csv/.tex      coverage, error, cost per graph x target x stopping rule (RQ2)
  summary_bias.csv            bias and RMSE at fixed walk counts (RQ1)
  summary_cwa.csv/.tex        closed-world gap (C4), for CWA and PCA confidence
  summary_linkpred.csv/.tex   MR, MRR, H@k, AMR (RQ3, RQ4)
  summary_neo4j.csv/.tex      Cypher vs sparse-matrix ground truth
  fig_rmse.png, fig_coverage.png, fig_cost.png, fig_cwa.png, fig_linkpred.png
"""
import glob
import os

import matplotlib
matplotlib.use("Agg")
import matplotlib.pyplot as plt
import numpy as np
import pandas as pd

# Change 1: old code (exp_rules.py was ported to Java, src/rc/ExpRules.java), replaced by the block below
# from exp_rules import RES
# Change 1: new code block for the results directory (same folder the Java code writes to)
RES = os.environ.get("RC_RESULTS", os.path.join(os.path.dirname(os.path.abspath(__file__)), "results"))

GRAPHS = ["nations", "umls", "wn18rr", "codex_m", "fb15k-237", "nell995", "yago3-10"]
# fixed categorical order (validated reference palette); identity never by rank
C1, C2, C3, C4 = "#2a78d6", "#eb6834", "#1baf7a", "#eda100"
INK, INK2, GRID = "#0b0b0b", "#52514e", "#e4e3df"
plt.rcParams.update({"font.size": 10, "axes.edgecolor": INK2, "axes.labelcolor": INK,
                     "xtick.color": INK2, "ytick.color": INK2, "axes.spines.top": False,
                     "axes.spines.right": False, "lines.linewidth": 2, "figure.dpi": 200,
                     "savefig.bbox": "tight"})
EST = [("naive", "naive (paper)", C1), ("ht", "Horvitz–Thompson", C2), ("snis", "importance-weighted", C3)]
TNAME = {"cwa": "CWA", "pcas": "PCA-S", "pcao": "PCA-O"}


def present(kind):
    return [g for g in GRAPHS if os.path.exists(os.path.join(RES, f"{g}_{kind}.csv"))]


def covered(d, lo, hi):
    return ((d[lo] <= d.truth + 1e-9) & (d.truth <= d[hi] + 1e-9)).mean()


def stops_table():
    rows = []
    for g in present("stops"):
        s = pd.read_csv(os.path.join(RES, f"{g}_stops.csv"))
        if "target" not in s:          # stale file from an older run
            continue
        for (mode, target, stop), d in s.groupby(["mode", "target", "stop"]):
            if stop == "budget":
                continue
            rows.append(dict(graph=g, mode=mode, target=target, stop=stop, rules=d.rule.nunique(),
                             runs=len(d), median_attempts=d.attempts.median(),
                             mean_attempts=d.attempts.mean(), budget_hit=d.budget_hit.mean(),
                             mae_naive=(d.naive - d.truth).abs().mean(),
                             mae_ht=(d.ht - d.truth).abs().mean(),
                             mae_snis=(d.snis - d.truth).abs().mean(),
                             cov_wilson=covered(d, "wil_lo", "wil_hi"),
                             cov_cs=covered(d, "cs_lo", "cs_hi"),
                             cov_cs_walk=covered(d, "csn_lo", "csn_hi") if target == "cwa" else np.nan,
                             err_gt_eps_naive=((d.naive - d.truth).abs() > 0.05).mean(),
                             err_gt_eps_ht=((d.ht - d.truth).abs() > 0.05).mean()))
    t = pd.DataFrame(rows)
    t.to_csv(os.path.join(RES, "summary_stops.csv"), index=False)
    return t


def bias_table():
    rows = []
    for g in present("traj"):
        t = pd.read_csv(os.path.join(RES, f"{g}_traj.csv"))
        if "target" not in t:
            continue
        for (mode, target, cp), d in t.groupby(["mode", "target", "checkpoint"]):
            r = dict(graph=g, mode=mode, target=target, walks=cp, n=len(d))
            for e, _, _ in EST:
                err = (d[e] - d.truth).dropna()
                r[f"bias_{e}"] = err.mean()
                r[f"rmse_{e}"] = np.sqrt((err ** 2).mean())
            rows.append(r)
    b = pd.DataFrame(rows)
    b.to_csv(os.path.join(RES, "summary_bias.csv"), index=False)
    return b


def fig_rmse(b, mode="entity", target="cwa"):
    gs = [g for g in GRAPHS if g in set(b.graph)]
    if not gs:
        return
    n = len(gs)
    cols = min(n, 4)
    rows = int(np.ceil(n / cols))
    fig, axes = plt.subplots(rows, cols, figsize=(3.1 * cols, 2.6 * rows), sharey=True, squeeze=False)
    for k, g in enumerate(gs):
        ax = axes[k // cols][k % cols]
        d = b[(b.graph == g) & (b["mode"] == mode) & (b.target == target)]
        for e, label, color in EST:
            ax.plot(d.walks, d[f"rmse_{e}"], color=color, label=label)
        ax.set_xscale("log"); ax.set_yscale("log")
        ax.set_title(g, fontsize=10, color=INK)
        ax.grid(True, which="major", color=GRID, linewidth=0.6)
        if k // cols == rows - 1:
            ax.set_xlabel("successful walks")
    for k in range(n, rows * cols):
        axes[k // cols][k % cols].axis("off")
    axes[0][0].set_ylabel("RMSE vs exact")
    if rows > 1:
        axes[1][0].set_ylabel("RMSE vs exact")
    handles, labels = axes[0][0].get_legend_handles_labels()
    fig.legend(handles, labels, loc="upper center", ncol=3, frameon=False, bbox_to_anchor=(0.5, 1.04))
    fig.tight_layout()
    fig.savefig(os.path.join(RES, f"fig_rmse_{mode}_{target}.png"))
    plt.close(fig)


def fig_coverage(t):
    if t.empty:
        return
    gs = [g for g in GRAPHS if g in set(t.graph)]
    d0 = t[(t.target == "cwa")]
    series = [(d0[(d0["mode"] == "entity") & (d0.stop == "wilson")], "cov_wilson", "Wilson, checked every batch", C1),
              (d0[(d0["mode"] == "entity") & (d0.stop == "cs")], "cov_cs_walk", "anytime CS on raw walks", C2),
              (d0[(d0["mode"] == "edge") & (d0.stop == "cs")], "cov_cs", "anytime CS, importance-weighted (ours)", C3)]
    fig, ax = plt.subplots(figsize=(7.5, 3.0))
    x = np.arange(len(gs))
    for k, (d, col, label, color) in enumerate(series):
        y = [d[d.graph == g][col].mean() for g in gs]
        ax.plot(x + (k - 1) * 0.2, y, "o", color=color, markersize=8, label=label)
    ax.axhline(0.95, color=INK2, linestyle="--", linewidth=1)
    ax.text(-0.45, 0.935, "promised 95%", color=INK2, fontsize=8.5, ha="left", va="top")
    ax.set_xticks(x, gs)
    ax.set_ylabel("coverage of exact CWA\nconfidence at stopping")
    ax.set_ylim(0, 1.05)
    ax.grid(True, axis="y", color=GRID, linewidth=0.6)
    ax.legend(frameon=False, fontsize=8.5, loc="lower left")
    fig.tight_layout()
    fig.savefig(os.path.join(RES, "fig_coverage.png"))
    plt.close(fig)


def fig_cost(t):
    if t.empty:
        return
    gs = [g for g in GRAPHS if g in set(t.graph)]
    d0 = t[t.target == "cwa"]
    stops = [("entity", "heuristic", "paper heuristic", C1), ("entity", "hoeffding", "class Hoeffding n", C4),
             ("entity", "wilson", "Wilson", C2), ("edge", "cs", "anytime CS (ours)", C3)]
    fig, ax = plt.subplots(figsize=(7.5, 2.8))
    x = np.arange(len(gs))
    w = 0.2
    for k, (mode, s, label, color) in enumerate(stops):
        y = [d0[(d0.graph == g) & (d0["mode"] == mode) & (d0.stop == s)].mean_attempts.mean() for g in gs]
        ax.bar(x + (k - 1.5) * w, y, width=w - 0.03, color=color, label=label)
    ax.set_xticks(x, gs)
    ax.set_ylabel("mean attempts to stop")
    ax.grid(True, axis="y", color=GRID, linewidth=0.6)
    ax.set_axisbelow(True)
    ax.legend(frameon=False, fontsize=8.5, ncol=4, loc="upper center", bbox_to_anchor=(0.5, 1.18))
    fig.tight_layout()
    fig.savefig(os.path.join(RES, "fig_cost.png"))
    plt.close(fig)


def cwa():
    rows, data = [], []
    for g in present("rules"):
        r = pd.read_csv(os.path.join(RES, f"{g}_rules.csv"))
        row = dict(graph=g, rules=len(r))
        for t, col in (("cwa", "conf"), ("pcas", "conf_pcas"), ("pcao", "conf_pcao")):
            if col not in r:
                continue
            gap = r[col + "_full"] - r[col]
            row[f"train_{t}"] = r[col].mean()
            row[f"full_{t}"] = r[col + "_full"].mean()
            row[f"gap_{t}"] = gap.mean()
            row[f"under_{t}"] = (gap > 1e-12).mean()
            if t == "cwa":
                data.append((g, gap.values))
        row["median_t_exact_s"] = r.t_exact.median()
        rows.append(row)
    c = pd.DataFrame(rows)
    c.to_csv(os.path.join(RES, "summary_cwa.csv"), index=False)
    if data:
        fig, ax = plt.subplots(figsize=(7.5, 2.8))
        ax.boxplot([d for _, d in data], tick_labels=[g for g, _ in data], showfliers=False,
                   medianprops=dict(color=C1, linewidth=2),
                   boxprops=dict(color=INK2), whiskerprops=dict(color=INK2), capprops=dict(color=INK2))
        ax.axhline(0, color=INK2, linewidth=0.8)
        ax.set_ylabel("conf(all splits) − conf(train)")
        ax.grid(True, axis="y", color=GRID, linewidth=0.6)
        fig.tight_layout()
        fig.savefig(os.path.join(RES, "fig_cwa.png"))
        plt.close(fig)
    return c


def linkpred():
    fs = sorted(f for f in glob.glob(os.path.join(RES, "*_linkpred.csv")) if "summary_" not in f)
    if not fs:
        return pd.DataFrame()
    lp = pd.concat([pd.read_csv(f) for f in fs])
    lp.to_csv(os.path.join(RES, "summary_linkpred.csv"), index=False)
    gs = [g for g in GRAPHS if g in set(lp.graph)]
    methods = [("exact", "exact", INK2), ("naive_heur", "paper sampler", C1),
               ("ht_heur", "Horvitz–Thompson", C2), ("snis_cs", "anytime CS (ours)", C3),
               ("TransE (course export)", "TransE (course)", C4)]
    fig, ax = plt.subplots(figsize=(7.5, 2.8))
    x = np.arange(len(gs))
    w = 0.16
    for k, (m, label, color) in enumerate(methods):
        y = [lp[(lp.graph == g) & (lp.method == m)].mrr.mean() for g in gs]
        ax.bar(x + (k - 2) * w, y, width=w - 0.02, color=color, label=label)
    ax.set_xticks(x, gs)
    ax.set_ylabel("MRR (filtered, test)")
    ax.grid(True, axis="y", color=GRID, linewidth=0.6)
    ax.set_axisbelow(True)
    ax.legend(frameon=False, fontsize=8.5, ncol=5, loc="upper center", bbox_to_anchor=(0.5, 1.18))
    fig.tight_layout()
    fig.savefig(os.path.join(RES, "fig_linkpred.png"))
    plt.close(fig)
    return lp


def neo4j():
    p = os.path.join(RES, "neo4j_check.csv")
    if not os.path.exists(p):
        return pd.DataFrame()
    n = pd.read_csv(p)
    rows = []
    for g in GRAPHS:
        d = n[n.graph == g]
        if d.empty:
            continue
        done = d[d.status != "timeout"]
        rows.append(dict(graph=g, rules=len(d), match=(d.status == "match").sum(),
                         mismatch=(d.status == "MISMATCH").sum(), timeout=(d.status == "timeout").sum(),
                         median_cypher_ms=1000 * done.t_cypher.median(),
                         median_sparse_ms=1000 * done.t_sparse.median(),
                         max_cypher_ms=1000 * done.t_cypher.max()))
    s = pd.DataFrame(rows)
    s.to_csv(os.path.join(RES, "summary_neo4j.csv"), index=False)
    return s


def to_tex(df, path, cols, fmt):
    lines = ["\\begin{tabular}{" + "l" * 2 + "r" * (len(cols) - 2) + "}", "\\toprule",
             " & ".join(h for _, h in cols) + " \\\\", "\\midrule"]
    for _, r in df.iterrows():
        cells = []
        for c, _ in cols:
            v = r[c]
            cells.append("--" if isinstance(v, float) and np.isnan(v) else fmt.get(c, "{}").format(v))
        lines.append(" & ".join(str(x).replace("_", "\\_") for x in cells) + " \\\\")
    lines += ["\\bottomrule", "\\end{tabular}"]
    open(path, "w").write("\n".join(lines) + "\n")


if __name__ == "__main__":
    t, b, c, lp, n = stops_table(), bias_table(), cwa(), linkpred(), neo4j()
    if not b.empty:
        for mode in ("entity", "edge"):
            for target in ("cwa", "pcas"):
                fig_rmse(b, mode, target)
    fig_coverage(t); fig_cost(t)
    if not t.empty:
        main = t[(t.target == "cwa") & (((t["mode"] == "entity") & t.stop.isin(["heuristic", "hoeffding", "wilson"]))
                                        | ((t["mode"] == "edge") & (t.stop == "cs")))].copy()
        main["graph"] = pd.Categorical(main.graph, GRAPHS)
        main = main.sort_values(["graph", "stop"])
        to_tex(main, os.path.join(RES, "summary_stops.tex"),
               [("graph", "Graph"), ("stop", "Stop"), ("mean_attempts", "Attempts"),
                ("mae_naive", "MAE naive"), ("mae_ht", "MAE HT"), ("mae_snis", "MAE IW"),
                ("cov_wilson", "Cov.\\ Wilson"), ("cov_cs", "Cov.\\ CS")],
               {"mean_attempts": "{:.0f}", "mae_naive": "{:.3f}", "mae_ht": "{:.3f}",
                "mae_snis": "{:.3f}", "cov_wilson": "{:.2f}", "cov_cs": "{:.2f}"})
    if not c.empty:
        to_tex(c, os.path.join(RES, "summary_cwa.tex"),
               [("graph", "Graph"), ("rules", "Rules"), ("train_cwa", "CWA train"), ("full_cwa", "CWA all"),
                ("under_cwa", "Share under"), ("train_pcas", "PCA-S train"), ("full_pcas", "PCA-S all"),
                ("under_pcas", "Share under")],
               {k: "{:.3f}" for k in ("train_cwa", "full_cwa", "train_pcas", "full_pcas")} |
               {"under_cwa": "{:.2f}", "under_pcas": "{:.2f}"})
    if not lp.empty:
        lp = lp.copy()
        lp["method"] = lp.method.map({"exact": "exact", "naive_heur": "paper (naive, heuristic stop)",
                                      "hoeffding": "class Hoeffding n", "ht_heur": "Horvitz--Thompson (heuristic stop)",
                                      "snis_cs": "ours (IW, CS stop)", "snis_rank": "ours, ranking-aware (C3)",
                                      "TransE (course export)": "TransE (course export)"})
        lp["attempts"] = lp.attempts.apply(lambda v: "" if pd.isna(v) or v == "" else f"{float(v):,.0f}")
        to_tex(lp, os.path.join(RES, "summary_linkpred.tex"),
               [("graph", "Graph"), ("method", "Confidence"), ("mrr", "MRR"), ("mr", "MR"), ("h10", "H@10"),
                ("amr", "AMR"), ("attempts", "Attempts")],
               {"mrr": "{:.3f}", "mr": "{:.1f}", "h10": "{:.3f}", "amr": "{:.3f}", "attempts": "{}"})
    if not n.empty:
        to_tex(n, os.path.join(RES, "summary_neo4j.tex"),
               [("graph", "Graph"), ("rules", "Rules"), ("match", "Match"), ("mismatch", "Mismatch"),
                ("timeout", "Timeout"), ("median_cypher_ms", "Cypher ms"), ("median_sparse_ms", "Sparse ms")],
               {"median_cypher_ms": "{:.0f}", "median_sparse_ms": "{:.1f}"})
    pd.set_option("display.width", 250)
    pd.set_option("display.max_columns", 30)
    for name, df in (("STOPS", t), ("CWA", c), ("LINKPRED", lp), ("NEO4J", n)):
        if not df.empty:
            print(f"\n== {name}\n" + df.round(3).to_string(index=False))
