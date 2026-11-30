# Execution flow and run log — CSCI 723 Rule-Confidence Project

Part 1 is the pipeline: the order scripts run in and what each one reads and writes.
Part 2 is the run log: every execution, newest at the bottom. Add an E-entry for each run with the date, command,
duration, outputs and outcome. Decisions behind these steps are in `decisions.md` (D-numbers).

---

## Part 1 — Execution flow (`code/run_all.sh`)

All commands run from `code/`. Inputs: `../KG/KG_Export.zip`, `../KG/KG_Ranks_Export.zip` (read in place, D3).

Since 2026-11-30 the pipeline is Java (D23): `javac -d build --release 17 src/rc/*.java`, then `java -cp build rc.<Class>`.
Python → Java: `kg_load.py`→`KgLoad`, `check_exact.py`→`CheckExact`, `check_pi.py`→`CheckPi`, `exp_rules.py`→`ExpRules`,
`exp_sampling.py`→`ExpSampling`, `exp_linkpred.py`→`ExpLinkpred`, `neo4j_export.py`→`Neo4jExport`, `neo4j_check.py`→`Neo4jCheck`.
Step 0 is the compile; the cache is now `cache/<g>.jbin`; `CheckPi` output is saved with `tee` to `results/check_pi_<g>.txt`.
The table below keeps the original Python command names.

| Step | Command | Reads | Writes | Owner |
|---|---|---|---|---|
| 1 Load | `python3 kg_load.py <7 graphs>` | KG zips | `cache/<g>.npz`, `cache/<g>_ranks*.npz` | Akanksha |
| 2 Exact check | `python3 check_exact.py <g> {2,3} 300` for nations, umls | cache | stdout only | Akanksha |
| 3 π check | `python3 check_pi.py <g> 30 200000` for nations, umls, wn18rr | cache | **stdout only** | Vedant |
| 4 Rules + ground truth | `python3 exp_rules.py <7 graphs>` | cache | `results/<g>_rules.csv` | Akanksha |
| 5a Sampling (small) | `python3 exp_sampling.py nations umls --seeds 5` | rules csv | `results/<g>_stops.csv`, `<g>_traj.csv` | Vedant / Samuel |
| 5b Sampling (large) | `python3 exp_sampling.py wn18rr codex_m fb15k-237 nell995 yago3-10 --seeds 3` | rules csv | same | Vedant / Samuel |
| 6 Link prediction | `python3 exp_linkpred.py nations umls wn18rr codex_m` | rules + ranks | `results/<g>_linkpred.csv` | Samuel / Akanksha |
| 7 Neo4j export | `NEO4J_CONF=$PWD/neo4j/conf python3 neo4j_export.py` | cache | `neo4j/import/{nodes,rels}.csv` | Akanksha |
| 8 Neo4j import | `neo4j-admin database import full neo4j ... --overwrite-destination=true` | import csv | `neo4j/data/` (isolated instance) | Akanksha |
| 9 Cypher check | `neo4j start; python3 neo4j_check.py; neo4j stop` (bolt 7688) | Neo4j + rules csv | `results/neo4j_check.csv` | Akanksha |
| 10 Analysis | `python3 analyze.py` | all results csv | `results/summary_*.{csv,tex}`, `fig_*.png`, `analysis_out.txt` | Samuel |
| 11 Report | `pdflatex report.tex` in `report/` | `results_text.tex`, `assessment.tex`, figures | `report/report.pdf` | all |
| 12 Slides | `python3 slides/build_slides.py` | results | `slides/Garg_Tolia_Whitney_RuleConfidence.pptx` | all |
| 13 Package | zip report + code | — | `Garg_Tolia_Whitney_CSCI723_Project.zip` | all |

Dependencies: 1 → (2, 3, 4, 7); 4 → (5, 6, 9); (5, 6, 9) → 10 → (11, 12) → 13.

---

## Part 2 — Run log

Reconstructed from file timestamps and `results/log_*.txt` for runs before 2026-11-30.

### E1 — 2026-11-23 14:22–14:23 · Load + exact check
- `kg_load.py` for all 7 graphs → `cache/*.npz` (14:22). `check_exact.py` added and run 14:23.
- Outcome: exact sparse confidence matches brute force (1,200 random rules on nations/umls, per report).

### E2 — 2026-11-23 14:56–15:48 · Embedding ranks cached
- `cache/nations_ranks.npz` (14:56), `nations_ranks2.npz` (15:36), `umls_ranks2` (15:46), `wn18rr_ranks2` (15:48),
  `codex_m_ranks2` (17:27). `*_ranks2` superseded the first nations version.

### E3 — 2026-11-23 ~14:5x–15:35 · Rule mining + ground truth (`exp_rules.py`)
- Log: `results/log_rules_big.txt` (14:59 for the large graphs); rules csv 15:34–15:35.
- Mined: codex_m 2,026 rules (80 s), fb15k-237 24,162 (334 s), nell995 11,482 (155 s), yago3-10 443 (47 s).
- Study rules kept: nations 245, umls 289, wn18rr 126, codex_m 237, fb15k-237 300, nell995 265, yago3-10 143.
- Note: under-filled strata (codex_m L1b1–L1b3, nell995 L2b3/L3b3) — D11b.

### E4 — 2026-11-23 15:36–15:51 · Sampling runs (4 parallel logs)
- `log_A.txt`: nations → codex_m (done 15:51; codex_m 137 s). `log_B.txt`: nell995, fb15k-237 (done 15:47; fb15k 168 s).
  `log_C.txt`: yago3-10 (done 15:46, 65 s), plus Neo4j check lines. Stops/traj csv 15:44–15:51.
- Outcome: CS coverage 98.4–100% on all graphs; summary in `results/summary_stops.*`.

### E5 — 2026-11-23 15:36–15:45 · Neo4j export, import, Cypher check
- 271,357 nodes, 1,861,098 relationships; isolated instance in `code/neo4j/`.
- Outcome: 30/30 match on all 7 graphs, 0 timeouts (`results/neo4j_check.csv`, 15:45). Max Cypher time 9.5 s (codex_m).

### E6 — 2026-11-23 15:44–17:27 · Link prediction (`exp_linkpred.py`, `log_D.txt`)
- nations 15:44, umls 15:46, wn18rr 15:48, codex_m 17:27 (longest step, ~1.5 h).
- Outcome: rules ≫ TransE (nations MRR 0.824 vs 0.188); codex_m bias-corrected AMR 0.866–0.867 vs naive 0.827 (exact 0.869);
  C3 used 1.5–1.9× more attempts.

### E7 — 2026-11-23 17:27 · Analysis
- `analyze.py` → `summary_*.csv/.tex`, figures, `analysis_out.txt`; `report/results_text.tex` + `assessment.tex` (17:27).

### E8 — 2026-11-24 14:47–14:51 · Mining refactor + π check + rebuild deliverables
- `rules.py` split into `sample_cyclic_paths` + `rules_from_paths` (D11); identical output checked.
- `check_pi.py` written and run on nations, umls, wn18rr (30 rules × 2 starts × 200,000 walks). Report quotes:
  Σπ within 0.003 of the success rate, median TV ratio 0.95–1.00, no pair with π = 0. **Output was not saved to a file.**
- `run_all.sh`, `README.md` updated 14:50; `report.pdf`, slides `.pptx`, `project_plan.pdf` and the project ZIP rebuilt 14:51.
- **Not done:** full pipeline rerun after the refactor; `results/` is still from E3–E7 (Nov 23).

### E9 — 2026-11-30 · Status review (no scripts run)
- Reviewed all files against the milestones; created `decisions.md` and `file_executions.md`.

### E10 — 2026-11-30 · Java port verification (output in the scratchpad, NOT in `code/results/`)
- `javac` (JDK 25, `--release 17`): clean. `PyRandom` vs CPython 3.14: identical draws and `sample()` results (both code paths).
- `KgLoad` all 7 graphs: 10.6 s; entity/relation/triple/split counts as before (e.g. yago3-10 123,182 / 37 / 1,089,040).
- `ExpRules nations umls wn18rr`: 12.6 s → 245 / 289 / 126 study rules, **text-identical** to the Python CSVs (17 columns).
- `ExpRules codex_m fb15k-237 nell995 yago3-10`: mined 2,026 / 24,162 / 11,482 / 443 rules (same as Python), same strata;
  mining ~10× faster (fb15k-237 28 s vs 334 s).
- `CheckExact nations 3 300`, `umls 3 300`: 0 mismatches vs brute force.
- `ExpSampling nations --seeds 5` (4 threads): 16 s. Coverage/MAE/median attempts match Python within noise.
- `ExpLinkpred nations`: 40 s. exact MRR 0.824 / AMR 0.837 and TransE 0.188 / 0.097, identical to Python.
- `CheckPi nations 30 200000`: max |Σπ − success rate| 0.0035, TV/noise median 0.99 (max 1.34), no pair with π = 0.
- Cypher text from `Neo4jCheck.cypher` identical to Python's for 40 umls rules. (Neo4j itself not run.)
- Large graphs: fb15k-237 (300), nell995 (265) and yago3-10 (143) rules CSVs **text-identical** to Python.
- **codex_m differs by one rule (issue I1):** the Nov 23 Python `codex_m_rules.csv` contains
  `child(X,Y) <= country of citizenship(X,A1), country of citizenship(Y,A1)` (body 27,367,452 pairs), whose path bound
  is 33,753,340 > `MAX_PATHS` = 2e7. Both the current Python code and Java skip it. Cause: codex_m was mined at 14:59
  (`log_rules_big.txt`, no "skipped" count → older `exp_rules.py` without the size filter); the file was only rewritten
  by `--add-pca` at 15:34. Java keeps 237 rules with the filter applied; 33 rows shift. Fixed by the full Java rerun (E-open-2).

### E11 — 2026-11-30 · Git + GitHub
- Python sources moved to `code/python_archive/` (local only); `analyze.py` reads `RC_RESULTS` or `code/results` (Change 1).
- Commit `d6b6758` on `main` (68 files, 2.4 MB; no course PDFs/datasets) → private repo
  https://github.com/AGMatrix/kg-rule-confidence-sampling (D28).

---

## Open execution items
- **E-open-1:** Run `CheckPi` (Java) on nations, umls and wn18rr (`run_all.sh` now tees to `results/check_pi_<g>.txt`); previously: rerun `check_pi.py` for nations, umls and wn18rr and save the output to `results/check_pi_<g>.txt`
  (e.g. `| tee`), so the numbers in the report have a file behind them.
- **E-open-2:** Full Java `./run_all.sh` run to regenerate all results (needed: sampled numbers change with the new RNG, D26). Rename the Nov 23 `code/results/` to `results_python_2026-11-23/` first. The codex_m link
  prediction alone takes ~1.5 h, and the run starts/stops the isolated Neo4j instance.
- **E-open-3:** After any rerun: rebuild `report.pdf`, the slides and the ZIP (steps 10–13).
