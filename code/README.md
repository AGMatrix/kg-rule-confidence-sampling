# Estimating Horn Rule Confidence by Statistical Sampling

CSCI 723 Advanced Topics project: Akanksha Garg, Vedant Tolia, Samuel Whitney.

All experiments use only the course knowledge-graph exports in `../KG/`
(`KG_Export.zip` for triples and splits, `KG_Ranks_Export.zip` for the embedding ranks).
The zips are read in place and never extracted. The course data is not part of this repository.

The computation is written in **Java** (JDK 17+, no external libraries). Only the tables and
figures (`analyze.py`) are Python.

## Reproduce

```sh
./run_all.sh          # JDK 17+; Neo4j 2026.x for the cross-check; python3 + pandas + matplotlib for analyze.py
```

Or step by step:

```sh
javac -d build --release 17 src/rc/*.java
java -cp build rc.ExpRules nations umls          # any class below; graphs as arguments
```

Everything lands in `results/` (override with `java -Drc.results=DIR ...` and `RC_RESULTS=DIR python3 analyze.py`):
per-graph CSVs, `summary_*.csv/.tex` tables and `fig_*.png` figures. `ExpSampling` runs rules in parallel
(`-Drc.threads=N`; default = all cores). `neo4j/conf/neo4j.conf` holds absolute paths for our machine;
edit the four `server.directories.*` lines before running elsewhere.

## Files (`src/rc/`)

| File | Owner | What it does |
|---|---|---|
| `KgLoad.java` | Akanksha | Streams GraphML from the zips into cached integer triples (`cache/*.jbin`); split 0/1/2 = train/valid/test; aligns embedding ranks by edge id |
| `KG.java`, `Rule.java` | Akanksha | Adjacency per relation and direction; rule encoding (`head\|rel:inv,...`) |
| `Rules.java` | Akanksha | Cyclic path rules (length 1–3). Mining in two decoupled steps: sample cyclic paths, then generalise them into rules. Exact confidence under object identity (sparse algebra, checked against brute force) |
| `Csr.java` | Akanksha | Sparse matrix (CSR) algebra used for exact confidence and walk probabilities |
| `PyRandom.java` | Akanksha | Bit-exact port of Python's `random.Random`, so mining and rule selection reproduce the original Python run exactly |
| `CheckExact.java` | Akanksha | Fast exact vs brute-force check; prints rules for hand checking |
| `CheckPi.java` | Vedant | Checks the Horvitz–Thompson selection probabilities pi(x,y) against observed walk frequencies |
| `ExpRules.java` | Akanksha | Stratified study rules per graph, ground truth (CWA, PCA-S, PCA-O), closed-world gap (C4) |
| `Sampler.java` | Vedant / Samuel | Random-walk sampler (entity or edge start), naive / Horvitz–Thompson / importance-weighted estimators, Wilson and anytime-valid betting confidence sequence, heuristic stops |
| `ExpSampling.java` | Vedant / Samuel | Error vs samples (RQ1), coverage and cost at stopping (RQ2) |
| `ExpLinkpred.java` | Samuel / Akanksha | Max-aggregation link prediction, ranking-aware stopping (C3), embedding comparison (RQ4) |
| `Neo4jExport.java`, `Neo4jCheck.java` | Akanksha | Bulk-import the 7 KGs into an isolated Neo4j instance (`neo4j/conf`, bolt port 7688) and recompute exact confidence of 30 rules per graph in Cypher (via `cypher-shell`) |
| `Util.java` | — | Paths, CSV I/O, Python-compatible number formatting |
| `../analyze.py` | Samuel | Tables and figures (Python) |

## Port from Python (2026-11-30)

The first version was Python (numpy/scipy). Checks of the Java port:

- Rule mining, study-rule selection and exact confidences are **identical** to the Python run
  (all 17 columns of `<g>_rules.csv`, apart from timing).
- `CheckExact`: 0 mismatches against brute force (300 rules each on nations and umls, length ≤ 3).
- The Cypher queries are character-for-character the same as the Python ones.
- The sampler uses Java's `SplittableRandom` instead of numpy's generator, so sampled estimates
  differ run by run but agree statistically (nations: coverage, error and cost within noise).
- Link prediction with exact confidence reproduces the Python numbers (nations MRR 0.824, AMR 0.837).

## Definitions

- **Rule:** `h(X,Y) <= b1(X,A1), ..., bn(A_{n-1},Y)`. An atom may be read backwards, and every variable binds a different entity (object identity, as in AnyBURL).
- **Confidence:** the share of distinct body pairs (X,Y) for which `h(X,Y)` holds in the training graph (CWA), or restricted to pairs with `h(X,_)` (PCA-S) or `h(_,Y)` (PCA-O), as in the class notes.
- **pi(x,y):** the probability that one sampler attempt ends in the pair (x,y). The estimators weight by it, and the sum of pi over all pairs equals the measured walk success rate, which serves as a correctness check.

## Open items

- The heuristic-stop defaults (`ATTEMPT_BUDGET`, `PAIR_CAP`, `DUP_STREAK` in `Sampler.java`) must be checked against Section 3.4 of Meilicke et al. (2024). The VLDB paper is paywalled, and the 2020 arXiv predecessor gives no budgets.
- Rules whose exact join exceeds 2e7 paths are skipped in the ground-truth set (`MAX_PATHS` in `ExpRules.java`).
