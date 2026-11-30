# Decisions log — CSCI 723 Rule-Confidence Project

Team: Akanksha Garg (data + exact baseline), Vedant Tolia (sampler), Samuel Whitney (stopping + evaluation).
Each entry: **decision → why → implications**. Newest entries at the bottom. Add a new entry (D-next) for every
decision; if a decision is reversed, mark the old one `SUPERSEDED by Dn` instead of deleting it.

Deadlines: M1 Nov 30 · M2 Dec 2 · M3 Dec 4 · ZIP (report + code) Dec 6 9pm · slides PDF + notes Dec 7 9pm.

---

## Scope and data

### D1 — Topic: AnyBURL §3.4 sampled rule confidence (2026-11-23)
- **Decision:** Take the course-listed topic "Estimate Horn rule confidence based on statistical sampling"
  (Meilicke et al., VLDB J 2024, §3.4).
- **Why:** Ties directly to course material (fact checking, estimations, subgraph matching).
- **Implications:** Ground truth must be exact confidence (CWA, PCA-S, PCA-O) so sampler error can be measured.
  The VLDB paper is paywalled, so some paper details (stop budgets) must be inferred — see D12.

### D2 — Only course datasets (2026-11-23)
- **Decision:** Use only the 7 KGs in `KG/KG_Export.zip` (nations, umls, wn18rr, fb15k-237, codex_m, nell995,
  yago3-10) and `KG/KG_Ranks_Export.zip` (TransE ranks). No external data, no published rule files.
- **Why:** Course requirement.
- **Implications:** The embedding baseline is limited to the course TransE export, which is weak
  (AMR 0.10–0.46), so the rule-vs-embedding comparison (RQ4) says more about that export than about embeddings in general.

### D3 — Read zips in place, never extract (2026-11-23)
- **Decision:** `kg_load.py` streams GraphML directly from the zips and caches integer triples as `code/cache/*.npz`.
- **Why:** Disk is ~97% full.
- **Implications:** First run is slow (parsing); later runs use the cache. Deleting `code/cache/` forces a re-parse.

### D4 — Split convention 0/1/2 = train/valid/test (2026-11-23)
- **Decision:** Edge property `split` gives 0 = train, 1 = valid, 2 = test. Rules are mined and their confidence is
  computed on split 0 only. Link prediction is filtered against all three splits.
- **Implications:** The closed-world gap (C4) is measured as train-only confidence vs. all-splits confidence.

## Rule language and confidence

### D5 — Cyclic path rules, length 1–3 (2026-11-23)
- **Decision:** `h(X,Y) <= b1(X,A1), …, bn(A_{n-1},Y)`, n ∈ {1,2,3}; atoms may be reversed.
- **Why:** AnyBURL mines n = 3. The class restricts to n ≤ 2, so n = 3 goes beyond the class.
- **Implications:** Acyclic rules, rules with constants, and two atoms on the same variable pair are out of scope
  (listed as future work). n = 3 joins blow up on hubs → D9.

### D6 — Object identity (2026-11-23)
- **Decision:** Every variable binds a distinct entity (AnyBURL semantics = injective `IsomorphismSearch` from class).
- **Implications:** Exact confidence needs inclusion–exclusion corrections on matrix products; Cypher queries need
  pairwise `<>` constraints; the sampler discards walks that revisit an entity.

### D7 — Confidence = distinct body pairs (CWA, PCA-S, PCA-O) (2026-11-23)
- **Decision:** Definitions from the class Fact-checking notes, over distinct (X,Y) pairs.
- **Implications:** Tail queries use PCA-S and head queries use PCA-O in link prediction (D15).

### D8 — Exact confidence by sparse matrix algebra (2026-11-23)
- **Decision:** Compute body-pair counts with sparse products plus object-identity corrections, not enumeration.
- **Why:** Enumeration is too slow on large graphs.
- **Implications:** Must be verified → brute force on 1,200 rules (`check_exact.py`) and Cypher on 210 rules (D10).

### D9 — Skip rules whose exact join exceeds 2e7 paths (2026-11-23)
- **Decision:** `MAX_PATHS = 2e7` in `exp_rules.py`.
- **Why:** Larger joins do not fit in memory.
- **Implications:** The rules where sampling matters most are missing from the ground truth. This is a stated
  limitation; it would need a separate evaluation without exact truth.

### D10 — Neo4j as independent oracle (2026-11-23)
- **Decision:** Bulk-import all 7 graphs into an **isolated** Neo4j 2026.10 instance (`code/neo4j/conf`, bolt 7688),
  one label per graph; recompute exact confidence for 30 rules/graph in Cypher; 300 s timeout.
- **Why:** Neo4j is the course system; Cypher expresses the subgraph-matching semantics directly.
- **Implications:** 210/210 match. Cypher is 15–50× slower than sparse algebra (a few hub rules ~9 s), so it is used
  only for cross-checking. `neo4j.conf` has absolute paths for this machine — edit the 4 `server.directories.*`
  lines before running elsewhere. Does not touch any other Neo4j database.

## Rule mining

### D11 — Decouple mining: sample cyclic paths → generalise to rules (2026-11-24)
- **Decision:** Split `rules.py` into `sample_cyclic_paths` and `rules_from_paths`.
- **Why:** Prof. Rivero's feedback (2026-11-24).
- **Implications:** Output is identical to the old single function, so Nov 23 results should still hold — but the full
  pipeline has not been rerun since (see `file_executions.md` E-open-2). Mining settings: up to 300 head facts per
  relation (per-graph `CFG` in `exp_rules.py`), up to 50 OI paths per length, keep rules produced by ≥ 2 head facts.

### D11b — Study-rule stratification (2026-11-23)
- **Decision:** ≤ 300 study rules per graph, stratified by length (1–3) × confidence bin (`BINS = 0, .05, .2, .5, 1.01`),
  body size ≥ 50, support ≥ 2.
- **Implications:** Some strata are under-filled on some graphs (e.g. codex_m L1b2 = 3, nell995 L2b3 = 7), so per-stratum
  numbers there are noisy.

## Sampling and estimators

### D12 — Paper-style heuristic stop defaults (2026-11-23) — OPEN
- **Decision:** `ATTEMPT_BUDGET = 20000`, `PAIR_CAP = 1000`, `DUP_STREAK = 500` in `sampler.py`.
- **Why:** This is our reading of §3.4. The VLDB 2024 paper is paywalled and the arXiv predecessor gives no budgets.
- **Implications:** The "paper" baseline numbers depend on these values. **Still open:** check them against the paper.
  The report's Limitations section says so.

### D13 — Horvitz–Thompson with per-pair π(x,y) (C1) (2026-11-23, reinforced 2026-11-24)
- **Decision:** Compute π(x,y) = probability that one walk attempt ends in (x,y), using the same object-identity matrix
  formulas on row-normalised matrices. Use it in Hájek-HT (`p = 1-(1-π)^N`) and importance-weighted estimators.
- **Why:** The walk is far from uniform, so the naive estimator is biased. Prof. Rivero: HT needs probabilities =
  query cost (like ComputeProbability), which hasn't been done for KGs — be careful.
- **Implications:** π must be verified → `check_pi.py` (Σπ vs walk success rate; TV distance vs a sample drawn from π;
  no walk may end in a pair with π = 0). The report quotes results (within 0.003; median TV ratio 0.95–1.00), but the
  output is printed to the terminal only and is not saved in `results/` (E-open-1).

### D14 — Edge-start walk variant (2026-11-23)
- **Decision:** Besides entity-start (paper), add a walk that starts from a uniform random edge of the first atom.
- **Implications:** Smaller weight bound → tighter CS; up to 62% fewer attempts. Every sampling result is reported for both modes.

### D15 — Four stopping rules on the same walks (C2) (2026-11-23)
- **Decision:** Heuristic (D12), Hoeffding n = 738 distinct pairs (class, ε = α = 0.05), Wilson half-width < ε,
  betting confidence sequence (Waudby-Smith & Ramdas), width < 2ε. ε = α = 0.05 everywhere.
- **Implications:** Only the CS kept 95% coverage on all 7 graphs (98.4–100%). Hoeffding had errors > ε in 13–21% of runs
  and never fires when a body has < 738 pairs. Wilson coverage was 70–79%. The CS weight bound uses max degree, so it is
  conservative on hubs (5–29% of runs hit the budget) → a degree-aware bound is the main open improvement.

### D16 — Seeds: 5 for nations/umls, 3 for the larger graphs (2026-11-23)
- **Why:** Runtime.
- **Implications:** Fewer seeds on the larger graphs → wider run-to-run variance there.

## Evaluation

### D17 — Course link-prediction protocol (2026-11-23)
- **Decision:** Max aggregation; PCA-S for tail queries, PCA-O for head queries; filtered ranks (train+valid+test);
  realistic tie ranks; MR, MRR, H@k, AMR. Top 20 most-mined rules per relation (`TOP_K`), ≤ 2,000 test triples (`MAX_TEST`).
- **Implications:** Run on nations, umls, wn18rr and codex_m only (not fb15k-237, nell995 or yago3-10) because of runtime.
  The bias hurts prediction only on codex_m (AMR: naive 0.827, bias-corrected 0.867, exact 0.869).

### D18 — Ranking-aware stopping (C3) kept as a negative result (2026-11-23)
- **Decision:** Report C3 even though it saved nothing (1.5–1.9× more attempts).
- **Implications:** It appears under "did not work well" in the report and slides.

## Deliverables and process

### D19 — Plan trimmed to the professor's required content (2026-11-24)
- **Decision:** `project_plan.pdf` keeps only the required content; novelty/publication framing removed from the plan.
- **Implications:** The report still lists C1–C4 and publication next steps. Check with the team whether to keep that
  in the final report.

### D20 — Files, not artifacts (2026-11-23)
- **Decision:** Deliver tex/pdf/pptx files; no Claude artifacts or Docs.
- **Implications:** Report = `report/report.tex` (+ `results_text.tex`, `assessment.tex` inputs); slides built by
  `slides/build_slides.py`; ZIP `Garg_Tolia_Whitney_CSCI723_Project.zip`.

### D21 — One-command reproducibility (2026-11-23)
- **Decision:** `code/run_all.sh` regenerates every number, table and figure from the course zips.
- **Implications:** Report numbers come from `results/summary_*.tex` / `analysis_out.txt` and must be regenerated, not hand-edited.

### D22 — Keep decision and execution logs (2026-11-30)
- **Decision:** Keep `decisions.md` (this file) and `file_executions.md` (execution flow + run log) in the project root.
- **Implications:** Every new decision gets a D-entry here. Every run of any script gets an E-entry in `file_executions.md`.

## Java port (2026-11-30)

### D23 — Rewrite the computation in Java; Python replaced (2026-11-30)
- **Decision:** Port everything that computes numbers to Java (`code/src/rc/`, package `rc`). Java *replaces*
  Python: the old `.py` files moved to `code/python_archive/` (kept locally, not in git). `analyze.py` (tables and
  figures) stays Python, because plotting in Java is clumsy.
- **Why:** User request ("convert code in java"; chose "Replace Python", "All except plots").
- **Implications:** `run_all.sh` compiles and runs Java and then calls `python3 analyze.py`. Graders need a JDK 17+
  as well as Python for the figures. The report/slides must describe the code as Java (not yet updated).

### D24 — No external Java libraries (2026-11-30)
- **Decision:** Plain JDK only: own CSR sparse matrices (`Csr.java`), JDK StAX for GraphML, JDK zip/gzip.
  The Neo4j check calls `cypher-shell` exactly as the Python did, so the Neo4j driver turned out not to be needed.
- **Implications:** `javac -d build --release 17 src/rc/*.java` is the whole build (no Gradle/Maven, nothing to download).

### D25 — Bit-exact port of Python's `random.Random` (2026-11-30)
- **Decision:** `PyRandom.java` reproduces CPython's MT19937 seeding, `getrandbits`, `_randbelow` and `sample`.
- **Why:** Mining, study-rule selection, `CheckExact` and the Neo4j rule sample used Python's `random`; reproducing
  it lets Java mine the *same* rules, so the port can be verified number for number.
- **Implications:** Verified: Java `<g>_rules.csv` is text-identical to the Nov 23 Python files (all 17 columns
  except timing) on 6 of 7 graphs. codex_m differs by one rule because the Nov 23 codex_m file came from an older
  `exp_rules.py` without the `MAX_PATHS` filter (D9; see `file_executions.md` E10, issue I1); Java follows the current code.

### D26 — Sampler RNG: Java `SplittableRandom` instead of numpy (2026-11-30)
- **Decision:** Walk sampling, test-triple subsampling and `CheckPi` rule selection use `SplittableRandom` with the
  same seeds (e.g. `1000*rule + seed`). numpy's PCG64 generator is not reproduced.
- **Implications:** Sampled estimates differ run by run from the Python numbers but agree statistically (nations:
  coverage, MAE, median attempts within noise). The link-prediction test subsample (2,000 of the test triples) differs
  on wn18rr and codex_m, so their link-prediction numbers will move slightly. **The report's sampling numbers must be
  regenerated from the Java run.**

### D27 — Parallel sampling runs (2026-11-30)
- **Decision:** `ExpSampling` runs rules in parallel (`-Drc.threads`, default all cores); each run has its own seed,
  so the output does not depend on the thread count.
- **Implications:** `t_run`/`t_setup` timings are measured under contention, so they are higher than single-threaded
  times. Use `-Drc.threads=1` when timings matter.

### D28 — GitHub repository; course materials excluded (2026-11-30)
- **Decision:** Push the project to a **private** GitHub repo. `.gitignore` excludes course materials (lecture/paper/
  assignment PDFs, the `KG/`, `SNA/`, `Proteins/`, `IMDB/` datasets), build output, caches, the local Neo4j database,
  large per-run CSVs (`*_traj.csv`, `*_stops.csv`) and the archived Python.
- **Why:** User request. Private because it is a course project with course-provided data; the user can make it public.
- **Implications:** A fresh clone needs the course zips copied into `KG/` before `run_all.sh` works.
