#!/bin/sh
# Reproduce every number, table and figure from the course KG exports (Java version).
# Expects ../KG/KG_Export.zip and ../KG/KG_Ranks_Export.zip (course data only).
# Needs JDK 17+ (javac, java). Neo4j 2026.x (neo4j, neo4j-admin, cypher-shell) for the
# cross-check, and python3 with pandas + matplotlib for the tables and figures (analyze.py).
set -e
cd "$(dirname "$0")"
mkdir -p results
GRAPHS="nations umls wn18rr codex_m fb15k-237 nell995 yago3-10"

javac -d build --release 17 src/rc/*.java          # compile (no external libraries)
J="java ${JAVA_OPTS:-} -cp build"

$J rc.KgLoad $GRAPHS                                 # parse + cache (code/cache/*.jbin)
for g in nations umls; do $J rc.CheckExact $g 2 300; $J rc.CheckExact $g 3 300; done
for g in nations umls wn18rr; do $J rc.CheckPi $g 30 200000 | tee results/check_pi_$g.txt; done
$J rc.ExpRules $GRAPHS                               # rules, exact CWA/PCA ground truth, closed-world gap
$J rc.ExpSampling nations umls --seeds 5             # sampler runs (RQ1, RQ2)
$J rc.ExpSampling wn18rr codex_m fb15k-237 nell995 yago3-10 --seeds 3
$J rc.ExpLinkpred nations umls wn18rr codex_m        # link prediction (RQ3, RQ4, C3)

# Neo4j cross-check (isolated instance under ./neo4j; does not touch other databases)
export NEO4J_CONF="$PWD/neo4j/conf"
$J rc.Neo4jExport
neo4j-admin database import full neo4j --nodes=neo4j/import/nodes.csv \
    --relationships=neo4j/import/rels.csv --overwrite-destination=true
neo4j start && sleep 20
$J rc.Neo4jCheck
neo4j stop

python3 analyze.py                                   # tables + figures in results/
