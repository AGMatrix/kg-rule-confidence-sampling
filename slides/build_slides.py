"""Build the editable presentation (python-pptx, native charts and tables,
speaker notes on every slide). Numbers are read from ../code/results.

    python3 build_slides.py   ->  Garg_Tolia_Whitney_RuleConfidence.pptx
"""
import os

import pandas as pd
from pptx import Presentation
from pptx.chart.data import CategoryChartData
from pptx.dml.color import RGBColor
from pptx.enum.chart import XL_CHART_TYPE, XL_LEGEND_POSITION, XL_LABEL_POSITION
from pptx.enum.shapes import MSO_SHAPE, MSO_CONNECTOR
from pptx.enum.text import PP_ALIGN, MSO_ANCHOR
from pptx.util import Inches, Pt, Emu

HERE = os.path.dirname(os.path.abspath(__file__))
RES = os.path.join(HERE, "..", "code", "results")
OUT = os.path.join(HERE, "Garg_Tolia_Whitney_RuleConfidence.pptx")

# ---- palette: deep ink for structure, aqua = "ours", chart hues match the report figures
INK = RGBColor(0x14, 0x21, 0x3D)      # dark slides, titles
INK2 = RGBColor(0x4A, 0x55, 0x68)     # secondary text
MUTED = RGBColor(0x8A, 0x93, 0xA3)
LIGHT = RGBColor(0xF2, 0xF5, 0xF8)    # card fill
WHITE = RGBColor(0xFF, 0xFF, 0xFF)
BLUE = RGBColor(0x2A, 0x78, 0xD6)     # paper / naive
ORANGE = RGBColor(0xEB, 0x68, 0x34)   # Horvitz-Thompson / raw walks
AQUA = RGBColor(0x1B, 0xAF, 0x7A)     # ours
YELLOW = RGBColor(0xED, 0xA1, 0x00)   # class Hoeffding / TransE
GREY = RGBColor(0x9A, 0xA0, 0xA8)
RED = RGBColor(0xD0, 0x3B, 0x3B)
HEAD, BODY = "Cambria", "Calibri"
GRAPHS = ["nations", "umls", "wn18rr", "codex_m", "fb15k-237", "nell995", "yago3-10"]
GLABEL = {"nations": "Nations", "umls": "UMLS", "wn18rr": "WN18RR", "codex_m": "CoDEx-M",
          "fb15k-237": "FB15k-237", "nell995": "NELL-995", "yago3-10": "YAGO3-10"}

prs = Presentation()
prs.slide_width, prs.slide_height = Inches(13.333), Inches(7.5)
BLANK = prs.slide_layouts[6]
W, H = prs.slide_width, prs.slide_height


# ------------------------------------------------------------------ helpers
def bg(slide, color):
    f = slide.background.fill
    f.solid()
    f.fore_color.rgb = color


def text(slide, x, y, w, h, runs, size=16, color=INK, font=BODY, bold=False, align=PP_ALIGN.LEFT,
         anchor=MSO_ANCHOR.TOP, name=None, italic=False):
    """runs: str, or list of paragraphs; a paragraph is str or list of (text, opts) runs."""
    tb = slide.shapes.add_textbox(Inches(x), Inches(y), Inches(w), Inches(h))
    if name:
        tb.name = name
    tf = tb.text_frame
    tf.word_wrap = True
    tf.vertical_anchor = anchor
    tf.margin_left = tf.margin_right = Inches(0.02)
    tf.margin_top = tf.margin_bottom = Inches(0.02)
    paras = runs if isinstance(runs, list) else [runs]
    for i, para in enumerate(paras):
        p = tf.paragraphs[0] if i == 0 else tf.add_paragraph()
        p.alignment = align
        parts = para if isinstance(para, list) else [(para, {})]
        for t, o in parts:
            r = p.add_run()
            r.text = t
            r.font.size = Pt(o.get("size", size))
            r.font.bold = o.get("bold", bold)
            r.font.italic = o.get("italic", italic)
            r.font.name = o.get("font", font)
            r.font.color.rgb = o.get("color", color)
        p.space_after = Pt(o.get("after", 6)) if parts else Pt(6)
    return tb


def bullets(slide, x, y, w, h, items, size=16, color=INK, after=8):
    tb = slide.shapes.add_textbox(Inches(x), Inches(y), Inches(w), Inches(h))
    tf = tb.text_frame
    tf.word_wrap = True
    tf.margin_left = tf.margin_right = Inches(0.02)
    for i, it in enumerate(items):
        p = tf.paragraphs[0] if i == 0 else tf.add_paragraph()
        parts = it if isinstance(it, list) else [(it, {})]
        first = True
        for t, o in parts:
            r = p.add_run()
            r.text = ("•  " if first else "") + t
            first = False
            r.font.size = Pt(o.get("size", size))
            r.font.bold = o.get("bold", False)
            r.font.name = BODY
            r.font.color.rgb = o.get("color", color)
        p.space_after = Pt(after)
    return tb


def title(slide, t, sub=None):
    text(slide, 0.6, 0.38, 12.1, 0.8, t, size=28, font=HEAD, bold=True, color=INK, name="Title")
    if sub:
        text(slide, 0.6, 1.12, 12.1, 0.45, sub, size=15, color=INK2, name="Subtitle")


def footer(slide, n, who):
    text(slide, 0.6, 7.02, 8, 0.3, f"CSCI 723 Advanced Topics  ·  Garg, Tolia, Whitney  ·  presenter: {who}",
         size=10, color=MUTED, name="Footer")
    text(slide, 12.2, 7.02, 0.6, 0.3, str(n), size=10, color=MUTED, align=PP_ALIGN.RIGHT, name="SlideNo")


def box(slide, x, y, w, h, fill=LIGHT, line=None, shape=MSO_SHAPE.ROUNDED_RECTANGLE, name=None):
    s = slide.shapes.add_shape(shape, Inches(x), Inches(y), Inches(w), Inches(h))
    if name:
        s.name = name
    s.fill.solid()
    s.fill.fore_color.rgb = fill
    if line is None:
        s.line.fill.background()
    else:
        s.line.color.rgb = line
        s.line.width = Pt(1.25)
    s.shadow.inherit = False
    if shape == MSO_SHAPE.ROUNDED_RECTANGLE:
        s.adjustments[0] = 0.08
    return s


def chip(slide, x, y, label, color=AQUA, w=0.62):
    s = box(slide, x, y, w, 0.36, fill=color, name=f"Chip {label}")
    s.adjustments[0] = 0.5
    tf = s.text_frame
    tf.margin_left = tf.margin_right = Inches(0.02)
    p = tf.paragraphs[0]
    p.alignment = PP_ALIGN.CENTER
    r = p.add_run()
    r.text = label
    r.font.size, r.font.bold, r.font.name = Pt(13), True, BODY
    r.font.color.rgb = WHITE
    tf.vertical_anchor = MSO_ANCHOR.MIDDLE
    return s


def stat(slide, x, y, w, big, small, color=AQUA, big_size=40):
    text(slide, x, y, w, 0.8, big, size=big_size, bold=True, color=color, font=HEAD)
    text(slide, x, y + 0.78, w, 0.8, small, size=13, color=INK2)


def arrow(slide, x1, y1, x2, y2, color=GREY):
    c = slide.shapes.add_connector(MSO_CONNECTOR.STRAIGHT, Inches(x1), Inches(y1), Inches(x2), Inches(y2))
    c.line.color.rgb = color
    c.line.width = Pt(1.5)
    ln = c.line._get_or_add_ln()
    from pptx.oxml.ns import qn
    from lxml import etree
    tail = etree.SubElement(ln, qn("a:tailEnd"))
    tail.set("type", "triangle")
    return c


def style_chart(chart, colors, legend=True, fmt='0.00', size=12, labels=False, maxv=None, minv=None):
    chart.font.size = Pt(size)
    chart.font.name = BODY
    chart.font.color.rgb = INK2
    chart.has_legend = legend
    if legend:
        chart.legend.position = XL_LEGEND_POSITION.TOP
        chart.legend.include_in_layout = False
        chart.legend.font.size = Pt(size)
    va = chart.value_axis
    va.has_major_gridlines = True
    va.major_gridlines.format.line.color.rgb = RGBColor(0xE4, 0xE3, 0xDF)
    va.format.line.fill.background()
    va.tick_labels.font.size = Pt(size - 1)
    va.tick_labels.number_format = fmt
    va.tick_labels.number_format_is_linked = False
    if maxv is not None:
        va.maximum_scale = maxv
    if minv is not None:
        va.minimum_scale = minv
    ca = chart.category_axis
    ca.format.line.color.rgb = GREY
    ca.tick_labels.font.size = Pt(size - 1)
    ca.has_major_gridlines = False
    for s, c in zip(chart.plots[0].series, colors):
        s.format.fill.solid()
        s.format.fill.fore_color.rgb = c
        s.format.line.fill.background()
    if labels:
        pl = chart.plots[0]
        pl.has_data_labels = True
        pl.data_labels.number_format = fmt
        pl.data_labels.number_format_is_linked = False
        pl.data_labels.font.size = Pt(size - 2)
        pl.data_labels.position = XL_LABEL_POSITION.OUTSIDE_END


def notes(slide, t):
    slide.notes_slide.notes_text_frame.text = t


def table(slide, x, y, w, h, header, rows, col_w=None, size=13, highlight_col=None):
    shp = slide.shapes.add_table(len(rows) + 1, len(header), Inches(x), Inches(y), Inches(w), Inches(h))
    t = shp.table
    if col_w:
        for i, cw in enumerate(col_w):
            t.columns[i].width = Inches(cw)
    for j, hd in enumerate(header):
        c = t.cell(0, j)
        c.fill.solid(); c.fill.fore_color.rgb = INK
        c.text = hd
        p = c.text_frame.paragraphs[0]
        p.runs[0].font.size, p.runs[0].font.bold, p.runs[0].font.name = Pt(size), True, BODY
        p.runs[0].font.color.rgb = WHITE
        p.alignment = PP_ALIGN.LEFT if j == 0 else PP_ALIGN.RIGHT
    for i, row in enumerate(rows, start=1):
        for j, v in enumerate(row):
            c = t.cell(i, j)
            c.fill.solid()
            c.fill.fore_color.rgb = LIGHT if i % 2 else WHITE
            c.text = str(v)
            p = c.text_frame.paragraphs[0]
            r = p.runs[0]
            r.font.size, r.font.name = Pt(size), BODY
            r.font.color.rgb = AQUA if (highlight_col is not None and j == highlight_col) else INK
            r.font.bold = highlight_col is not None and j == highlight_col
            p.alignment = PP_ALIGN.LEFT if j == 0 else PP_ALIGN.RIGHT
    return shp


# ------------------------------------------------------------------ data
st = pd.read_csv(os.path.join(RES, "summary_stops.csv"))
bias = pd.read_csv(os.path.join(RES, "summary_bias.csv"))
cwa = pd.read_csv(os.path.join(RES, "summary_cwa.csv"))
lp = pd.read_csv(os.path.join(RES, "summary_linkpred.csv"))
n4 = pd.read_csv(os.path.join(RES, "summary_neo4j.csv"))
gs = [g for g in GRAPHS if g in set(st.graph)]


def sv(graph, mode, target, stop, col):
    d = st[(st.graph == graph) & (st["mode"] == mode) & (st.target == target) & (st.stop == stop)]
    return float(d[col].iloc[0])


# ================================================================== slides
# 1 title -----------------------------------------------------------------
s = prs.slides.add_slide(BLANK); bg(s, INK)
text(s, 0.8, 1.6, 11.5, 1.6, "Anytime-Valid, Bias-Corrected Sampling of Horn Rule Confidence",
     size=40, font=HEAD, bold=True, color=WHITE, name="Title")
text(s, 0.8, 3.3, 11.5, 0.8, "Estimating rule confidence in knowledge graphs without the full join, with a guarantee",
     size=18, color=RGBColor(0xC9, 0xD6, 0xE8))
for i, (c, lab) in enumerate([(BLUE, "C1 bias"), (AQUA, "C2 anytime-valid"), (YELLOW, "C3 ranking"), (ORANGE, "C4 closed world")]):
    chip(s, 0.8 + i * 2.25, 4.3, lab, color=c, w=2.05)
text(s, 0.8, 5.5, 11, 0.5, "Akanksha Garg  ·  Vedant Tolia  ·  Samuel Whitney", size=20, color=WHITE, bold=True)
text(s, 0.8, 6.05, 11, 0.5, "CSCI 723 Advanced Database Skills: Graph Databases  ·  Advanced topics project  ·  December 2026",
     size=14, color=RGBColor(0xC9, 0xD6, 0xE8))
notes(s, "AKANKSHA (about 30 s). Introduce the team and the topic from the course list: estimating Horn rule "
         "confidence by statistical sampling. One sentence on the result: the standard sampler is biased and its "
         "stopping rules overpromise; we fix both, and verify everything against exact confidence computed in "
         "sparse matrices and in Neo4j. Suggested split: Akanksha slides 1-5 and 11, Vedant slides 6-9, "
         "Samuel slides 10 and 12-14 (about 6 minutes each).")

# 2 problem -------------------------------------------------------------------
s = prs.slides.add_slide(BLANK); bg(s, WHITE)
title(s, "Confidence needs a join, so rule learners sample",
      "The question: how good is the sampled confidence, and when is it safe to stop?")
box(s, 0.6, 1.85, 6.6, 4.8, fill=LIGHT, name="Rule card")
text(s, 0.9, 2.05, 6.1, 0.4, "A Horn rule is a subgraph-matching query", size=18, bold=True, font=HEAD)
text(s, 0.9, 2.6, 6.1, 0.5, "nationality(X,Y)  ⇐  bornIn(X,A), locatedIn(A,Y)", size=14, color=BLUE, font="Courier New")
bullets(s, 0.9, 3.3, 6.1, 3.2, [
    [("Body pairs B: ", {"bold": True}), ("all (X,Y) the body matches; variables bind distinct entities", {})],
    [("Confidence: ", {"bold": True}), ("share of B where the head also holds (CWA), or a PCA variant", {})],
    [("Exact = full join. ", {"bold": True}), ("Hub entities and 3-atom bodies make it explode", {})],
    [("AnyBURL samples ", {"bold": True}), ("random walks and stops on fixed budgets", {})],
], size=15)
stat(s, 7.8, 1.9, 2.4, "7", "course knowledge graphs, and nothing else", color=INK)
stat(s, 10.3, 1.9, 2.6, "1.86 M", "edges loaded into Neo4j", color=INK)
stat(s, 7.8, 3.55, 2.4, "1,605", "study rules with exact confidence", color=INK)
stat(s, 10.3, 3.55, 2.6, "11,766", "sampling runs, 20,000 attempts each", color=INK)
text(s, 7.8, 5.35, 5.0, 1.3, [[("Our answer: ", {"bold": True, "color": AQUA}),
                              ("correct the walk bias with Horvitz–Thompson weights and stop with an anytime-valid "
                               "confidence sequence.", {})]], size=16)
footer(s, 2, "Akanksha")
notes(s, "AKANKSHA (1 min). Explain a rule as a query pattern, the body pairs, and confidence. Exact confidence means "
         "evaluating the join, which is what Neo4j does in Cypher. AnyBURL (Meilicke et al., VLDB J. 2024, section 3.4) "
         "samples body groundings by random walks instead. We only used the seven course KGs: Nations, UMLS, WN18RR, "
         "CoDEx-M, FB15k-237, NELL-995 and YAGO3-10.")

# 3 class connections -------------------------------------------------------
s = prs.slides.add_slide(BLANK); bg(s, WHITE)
title(s, "Built on four units of the course", "Each piece of the method maps to class notes we reused")
cards = [
    ("Subgraph matching", "IsomorphismSearch maps query nodes injectively; that is AnyBURL's object identity", BLUE),
    ("Fact checking", "Support, CWA confidence, and PCA confidence ConfS / ConfO; rule shapes up to length 3", ORANGE),
    ("Estimations", "Hoeffding sample size n ≥ ln(2/α)/(2ε²) = 738; Horvitz–Thompson with ComputeProbability", AQUA),
    ("Fact-checking evaluation", "Filtered realistic ranks, MR, MRR, H@k and AMR; Tiwari, Bansal & Rivero (WWW '21)", YELLOW),
]
for i, (h, b, c) in enumerate(cards):
    x = 0.6 + i * 3.1
    box(s, x, 1.85, 2.9, 3.4, fill=LIGHT, name=f"Card {h}")
    chip(s, x + 0.25, 2.1, str(i + 1), color=c, w=0.45)
    text(s, x + 0.25, 2.65, 2.45, 0.8, h, size=17, bold=True, font=HEAD)
    text(s, x + 0.25, 3.45, 2.45, 1.8, b, size=14, color=INK2)
box(s, 0.6, 5.55, 12.1, 1.15, fill=INK, name="Neo4j band")
text(s, 0.9, 5.7, 11.5, 0.9, [[("Neo4j: ", {"bold": True, "color": AQUA}),
                               ("all seven graphs bulk-imported (271,357 nodes, 1,861,098 relationships); every rule "
                                "also evaluated as a Cypher pattern query to cross-check our ground truth.",
                                {"color": WHITE})]], size=16, anchor=MSO_ANCHOR.MIDDLE)
footer(s, 3, "Akanksha")
notes(s, "AKANKSHA (1 min). Tie to class: the rule body is a subgraph-matching query, and the injectivity check "
         "(v not in ran phi) in IsomorphismSearch is exactly object identity. Confidence definitions (CWA, PCA) come from "
         "the fact checking notes; the Hoeffding sample size and the Horvitz-Thompson idea come from the estimations "
         "notes; the evaluation follows the fact-checking evaluation notes and the WWW'21 paper. We used Neo4j as in "
         "the assignments.")

# 4 pipeline -------------------------------------------------------------------
s = prs.slides.add_slide(BLANK); bg(s, WHITE)
title(s, "One pipeline, two independent sources of truth", "Exact confidence is computed twice; the samplers are judged against it")
nodes = [
    (0.6, 2.2, "KG_Export.zip", "7 GraphML graphs, train / valid / test split per edge", INK),
    (3.75, 1.75, "Sparse joins", "exact CWA, PCA-S, PCA-O with object-identity corrections", BLUE),
    (3.75, 3.85, "Neo4j + Cypher", "same rules as pattern queries; must match exactly", BLUE),
    (6.9, 2.8, "Walk sampler", "paper walk or edge-start walk; π(x,y) per sampled pair", ORANGE),
    (10.0, 1.75, "Estimators + stops", "naive, Horvitz–Thompson, importance-weighted; heuristic, Hoeffding, Wilson, CS", AQUA),
    (10.0, 3.85, "Link prediction", "course protocol; compared with course TransE ranks", AQUA),
]
for x, y, h, b, c in nodes:
    box(s, x, y, 2.75, 1.65, fill=WHITE, line=c, name=f"Node {h}")
    text(s, x + 0.18, y + 0.15, 2.4, 0.4, h, size=16, bold=True, font=HEAD, color=c)
    text(s, x + 0.18, y + 0.6, 2.4, 1.0, b, size=13, color=INK2)
arrow(s, 3.35, 2.75, 3.75, 2.55); arrow(s, 3.35, 3.25, 3.75, 4.5)
arrow(s, 6.5, 2.6, 6.9, 3.35); arrow(s, 9.65, 3.4, 10.0, 2.6); arrow(s, 9.65, 3.9, 10.0, 4.6)
text(s, 0.6, 5.95, 12.1, 0.9, [[("Rules: ", {"bold": True}),
                               ("sample cyclic paths from training edges, then generalise them into rules; per graph up to 300 study rules, stratified by "
                                "length (1–3 atoms) and confidence; ε = α = 0.05; 3–5 seeds × 2 walk modes.", {})]],
     size=15, color=INK2)
footer(s, 4, "Akanksha")
notes(s, "AKANKSHA (1 min). Walk through the pipeline left to right. Data comes only from the course export. Exact "
         "confidence is computed twice, once with sparse matrix products plus object-identity corrections and once "
         "in Neo4j with Cypher. The sampler and the estimators are then evaluated against that truth. Link prediction "
         "uses the class protocol.")

# 5 ground truth -------------------------------------------------------------
s = prs.slides.add_slide(BLANK); bg(s, WHITE)
title(s, "Ground truth verified: 210 of 210 rules match Neo4j",
      "Support, body size and both PCA denominators agree exactly on every graph")
rows = []
for _, r in n4.iterrows():
    rows.append([GLABEL[r.graph], f"{int(r.match)}/{int(r.rules)}", f"{r.median_cypher_ms:.0f}",
                 f"{r.median_sparse_ms:.1f}", f"{r.max_cypher_ms / 1000:.1f}"])
table(s, 0.6, 1.85, 7.4, 4.2, ["Graph", "Cypher = sparse", "Cypher ms", "Sparse ms", "Max Cypher s"], rows,
      col_w=[1.8, 1.7, 1.3, 1.3, 1.3], size=14, highlight_col=1)
stat(s, 8.6, 1.9, 4.1, "210 / 210", "rules identical in Cypher and in sparse joins", color=AQUA)
stat(s, 8.6, 3.45, 4.1, "1,200", "rules also checked against brute-force enumeration", color=INK)
stat(s, 8.6, 5.0, 4.1, "15–50×", "Cypher is slower than sparse joins; up to 9.5 s for hub rules", color=INK)
footer(s, 5, "Akanksha")
notes(s, "AKANKSHA (1.5 min). The 2- and 3-atom object-identity formulas were checked against brute force and then "
         "independently against Cypher in Neo4j, 30 rules per graph: all four counts identical. Cypher is slower for "
         "exact counting (median tens of ms, up to 9.5 s on hub-heavy rules in CoDEx-M and YAGO3-10), which is the "
         "cost that motivates sampling. Hand over to Vedant.")

# 6 why biased -----------------------------------------------------------------
s = prs.slides.add_slide(BLANK); bg(s, WHITE)
title(s, "Random walks do not draw body pairs uniformly", "Low-degree paths are oversampled, so the plain estimate is biased")
box(s, 0.6, 1.85, 6.3, 4.85, fill=LIGHT, name="Toy example")
text(s, 0.9, 2.0, 5.8, 0.4, "Toy body b1(X,A), b2(A,Y) from start X", size=16, bold=True, font=HEAD)
# small tree drawing
def node(x, y, lab, c=WHITE, lc=INK2):
    o = s.shapes.add_shape(MSO_SHAPE.OVAL, Inches(x), Inches(y), Inches(0.55), Inches(0.55))
    o.fill.solid(); o.fill.fore_color.rgb = c; o.line.color.rgb = lc; o.line.width = Pt(1.25)
    tf = o.text_frame; tf.margin_left = tf.margin_right = 0
    p = tf.paragraphs[0]; p.alignment = PP_ALIGN.CENTER
    r = p.add_run(); r.text = lab; r.font.size = Pt(12); r.font.bold = True; r.font.color.rgb = INK; r.font.name = BODY
    return o
node(1.0, 3.6, "X")
node(2.55, 2.75, "A1"); node(2.55, 4.45, "A2")
node(4.3, 2.75, "y1", c=RGBColor(0xFD, 0xE8, 0xDD), lc=ORANGE)
for k, yy in enumerate([3.85, 4.45, 5.05]):
    node(4.3, yy, f"y{k + 2}", c=RGBColor(0xDD, 0xF3, 0xEA), lc=AQUA)
arrow(s, 1.55, 3.75, 2.55, 3.0); arrow(s, 1.55, 4.0, 2.55, 4.7)
arrow(s, 3.1, 3.02, 4.3, 3.02)
for yy in [4.12, 4.72, 5.32]:
    arrow(s, 3.1, 4.72, 4.3, yy)
text(s, 4.95, 2.8, 1.8, 0.5, "p = 1/2", size=14, bold=True, color=ORANGE)
text(s, 4.95, 4.45, 1.8, 0.5, "p = 1/6 each", size=14, bold=True, color=AQUA)
text(s, 0.9, 5.75, 5.8, 0.9, "Uniform over the 4 pairs would give each 1/4. The walk picks y1 three times as often as y2–y4.",
     size=14, color=INK2)
text(s, 7.3, 1.9, 5.4, 0.4, "Probability that one attempt ends in (x, y)", size=15, bold=True, font=HEAD)
text(s, 7.3, 2.45, 5.4, 0.7, "π(x,y) = (1/|S|) · Σ over paths x→y of  Π 1/deg", size=15, color=BLUE, font="Cambria Math")
bullets(s, 7.3, 3.3, 5.4, 3.4, [
    "Each factor is the class's conditional probability 1/|Refine(·)|",
    "Summing over all paths to the same pair turns it into a per-pair probability",
    "Check: Σ π matches the walk success rate (±0.003), and per-pair π matches observed frequencies up to sampling noise",
    [("Bias: ", {"bold": True}), ("the paper's share of distinct sampled pairs weights pairs by π, not uniformly", {})],
], size=15)
footer(s, 6, "Vedant")
notes(s, "VEDANT (1.5 min). Explain the walk: uniform start, uniform neighbour, discard dead ends and repeated entities. "
         "In the toy example the walk reaches y1 with probability 1/2 but each of y2-y4 with 1/6, while confidence "
         "counts each pair once. pi(x,y) is the class's ComputeProbability idea (product of 1/|Refine|) summed over all "
         "paths to the same pair. Because the walk fixes the atom order, we get pi for every pair from a few sparse "
         "matrix products per rule, instead of one query-cost computation per sample. check_pi.py verifies it: "
         "200,000 walks per rule, and the observed pair frequencies differ from pi only by sampling noise.")

# 7 C1 results -------------------------------------------------------------------
s = prs.slides.add_slide(BLANK); bg(s, WHITE)
title(s, "Horvitz–Thompson removes the bias: 3–15× lower error",
      "RMSE against exact CWA confidence after 10,000 walks (paper sampler)")
chip(s, 12.05, 0.45, "C1", color=BLUE)
d = bias[(bias["mode"] == "entity") & (bias.target == "cwa") & (bias.walks == 10000)].set_index("graph")
cd = CategoryChartData()
cd.categories = [GLABEL[g] for g in gs]
cd.add_series("naive (paper)", [round(float(d.loc[g, "rmse_naive"]), 4) for g in gs])
cd.add_series("Horvitz–Thompson", [round(float(d.loc[g, "rmse_ht"]), 4) for g in gs])
cd.add_series("importance-weighted", [round(float(d.loc[g, "rmse_snis"]), 4) for g in gs])
ch = s.shapes.add_chart(XL_CHART_TYPE.COLUMN_CLUSTERED, Inches(0.6), Inches(1.75), Inches(8.3), Inches(5.0), cd).chart
style_chart(ch, [BLUE, ORANGE, AQUA], fmt="0.00", size=13)
ch.plots[0].gap_width = 60
stat(s, 9.3, 1.9, 3.6, "+0.001 to +0.024", "bias of the paper's estimate left after 10,000 walks on the large graphs", color=BLUE, big_size=24)
stat(s, 9.3, 3.5, 3.5, "± 0.0003", "bias of Horvitz–Thompson at the same budget", color=ORANGE, big_size=24)
text(s, 9.3, 5.1, 3.5, 1.6, "Nations and UMLS: no difference, since small bodies get fully enumerated and the naive share becomes exact.",
     size=14, color=INK2)
footer(s, 7, "Vedant")
notes(s, "VEDANT (1.5 min). On the five larger graphs the paper's naive estimate plateaus: bias stays positive after "
         "10,000 walks. Horvitz-Thompson uses the inclusion probability 1-(1-pi)^N of each distinct pair and is unbiased; "
         "RMSE drops 3-15x. The importance-weighted estimator is also unbiased but slightly noisier because it ignores "
         "duplicates. On the two small graphs everything converges because the sampler sees every pair.")

# 8 sampler error at stop ----------------------------------------------------------
s = prs.slides.add_slide(BLANK); bg(s, WHITE)
title(s, "Up to 1 in 5 paper estimates miss by more than 0.05",
      "Share of runs with |estimate − exact| > 0.05 at the heuristic stop (CWA, paper sampler)")
chip(s, 12.05, 0.45, "C1", color=BLUE)
cd = CategoryChartData()
cd.categories = [GLABEL[g] for g in gs]
cd.add_series("naive (paper)", [round(sv(g, "entity", "cwa", "heuristic", "err_gt_eps_naive"), 3) for g in gs])
cd.add_series("Horvitz–Thompson", [round(sv(g, "entity", "cwa", "heuristic", "err_gt_eps_ht"), 3) for g in gs])
ch = s.shapes.add_chart(XL_CHART_TYPE.COLUMN_CLUSTERED, Inches(0.6), Inches(1.75), Inches(8.3), Inches(5.0), cd).chart
style_chart(ch, [BLUE, ORANGE], fmt="0%", size=13, labels=True)
ch.plots[0].gap_width = 70
stat(s, 9.3, 1.9, 3.5, "12–20%", "of naive estimates off by more than ε on the five larger graphs", color=BLUE)
stat(s, 9.3, 3.55, 3.5, "0.4–3%", "for Horvitz–Thompson, from the same walks", color=ORANGE)
text(s, 9.3, 5.2, 3.5, 1.4, "Same walks, same stopping point: only the estimator changes.", size=14, color=INK2)
footer(s, 8, "Vedant")
notes(s, "VEDANT (1 min). Same runs, same stopping point (the paper-style heuristic: 20,000 attempts, 1,000 distinct "
         "pairs or a 500-pair duplicate streak). The naive estimate misses by more than epsilon in 12-20% of runs on "
         "the larger graphs; the HT estimate in 0.4-3%. The fix is free: no extra walks.")

# 9 class Hoeffding & cost ---------------------------------------------------------
s = prs.slides.add_slide(BLANK); bg(s, WHITE)
title(s, "Class Hoeffding n is no guarantee for walk samples",
      "Mean attempts until each rule stops (CWA); the budget is 20,000 attempts")
chip(s, 12.05, 0.45, "C2", color=AQUA)
cd = CategoryChartData()
cd.categories = [GLABEL[g] for g in gs]
cd.add_series("paper heuristic", [round(sv(g, "entity", "cwa", "heuristic", "mean_attempts")) for g in gs])
cd.add_series("class Hoeffding n = 738", [round(sv(g, "entity", "cwa", "hoeffding", "mean_attempts")) for g in gs])
cd.add_series("Wilson", [round(sv(g, "entity", "cwa", "wilson", "mean_attempts")) for g in gs])
cd.add_series("anytime CS (ours, edge start)", [round(sv(g, "edge", "cwa", "cs", "mean_attempts")) for g in gs])
ch = s.shapes.add_chart(XL_CHART_TYPE.COLUMN_CLUSTERED, Inches(0.6), Inches(1.75), Inches(8.3), Inches(5.0), cd).chart
style_chart(ch, [BLUE, YELLOW, ORANGE, AQUA], fmt="#,##0", size=12, maxv=20000)
ch.plots[0].gap_width = 50
bullets(s, 9.3, 1.9, 3.6, 4.8, [
    [("Never fires on small bodies: ", {"bold": True}), ("100% of Nations runs and 86% of UMLS runs hit the budget", {})],
    [("Misses its promise: ", {"bold": True}), ("error > 0.05 in 13–21% of runs on the large graphs", {})],
    [("Why: ", {"bold": True}), ("Hoeffding assumes uniform draws; walks are not", {})],
    [("Edge start ", {"bold": True, "color": AQUA}), ("cuts our attempts by 30–62% on the larger graphs", {})],
], size=14)
footer(s, 9, "Vedant")
notes(s, "VEDANT (1.5 min). The class notes give n >= ln(2/alpha)/(2 eps^2) = 738 distinct pairs. Two problems: "
         "when the body has fewer than 738 pairs it never fires (use the finite-population version, eq. 8 in the "
         "notes), and with walk sampling it misses by more than epsilon in 13-21% of runs. Our confidence sequence "
         "stops at a similar cost to the paper heuristic. Hand over to Samuel.")

# 10 coverage ------------------------------------------------------------------------
s = prs.slides.add_slide(BLANK); bg(s, WHITE)
title(s, "Only the anytime-valid sequence keeps its promise",
      "Share of runs whose interval contains the exact CWA confidence when sampling stops")
chip(s, 12.05, 0.45, "C2", color=AQUA)
cd = CategoryChartData()
cd.categories = [GLABEL[g] for g in gs]
cd.add_series("Wilson, checked every batch", [round(sv(g, "entity", "cwa", "wilson", "cov_wilson"), 3) for g in gs])
cd.add_series("anytime CS on raw walks", [round(sv(g, "entity", "cwa", "cs", "cov_cs_walk"), 3) for g in gs])
cd.add_series("anytime CS, weighted (ours)", [round(sv(g, "edge", "cwa", "cs", "cov_cs"), 3) for g in gs])
ch = s.shapes.add_chart(XL_CHART_TYPE.COLUMN_CLUSTERED, Inches(0.6), Inches(1.75), Inches(8.3), Inches(5.0), cd).chart
style_chart(ch, [BLUE, ORANGE, AQUA], fmt="0%", size=12, maxv=1.0, minv=0)
ch.plots[0].gap_width = 60
stat(s, 9.3, 1.9, 3.5, "98.4–100%", "coverage of our sequence on all 7 graphs, CWA and both PCA confidences", color=AQUA)
stat(s, 9.3, 3.55, 3.5, "70–79%", "Wilson on the five larger graphs (promised 95%)", color=BLUE)
text(s, 9.3, 5.15, 3.5, 1.6, "Same sequence on raw walks: 35–67%. It is valid, but for the walk-weighted mean, not the confidence.",
     size=14, color=INK2)
footer(s, 10, "Samuel")
notes(s, "SAMUEL (1.5 min). Our sequence is a betting martingale per candidate value theta (Waudby-Smith and Ramdas); "
         "by Ville's inequality it stays valid however early we stop. Weighted by 1/pi it targets the true confidence: "
         "98.4-100% coverage. Wilson checked repeatedly on biased walks: 70-79%. The raw-walk control isolates the "
         "cause: the method is fine, the target is wrong without the weights.")

# 11 closed world -----------------------------------------------------------------------
s = prs.slides.add_slide(BLANK); bg(s, WHITE)
title(s, "Training-split confidence is too low on small graphs", "Mean confidence gain when validation and test edges are added (C4)")
chip(s, 12.05, 0.45, "C4", color=ORANGE)
cd = CategoryChartData()
cg = cwa.set_index("graph")
cd.categories = [GLABEL[g] for g in gs]
cd.add_series("CWA", [round(float(cg.loc[g, "gap_cwa"]), 3) for g in gs])
cd.add_series("PCA-S", [round(float(cg.loc[g, "gap_pcas"]), 3) for g in gs])
ch = s.shapes.add_chart(XL_CHART_TYPE.COLUMN_CLUSTERED, Inches(0.6), Inches(1.75), Inches(8.3), Inches(5.0), cd).chart
style_chart(ch, [INK2, ORANGE], fmt="0.00", size=13, labels=True)
ch.plots[0].gap_width = 70
stat(s, 9.3, 1.9, 3.5, "90–94%", "of rules underestimated on Nations and UMLS", color=ORANGE)
stat(s, 9.3, 3.55, 3.5, "≤ 0.02", "gap on the five larger graphs", color=INK)
text(s, 9.3, 5.15, 3.5, 1.6, "FB15k-237 PCA-S even drops slightly: new test edges also enlarge the PCA denominator.",
     size=14, color=INK2)
footer(s, 11, "Akanksha")
notes(s, "AKANKSHA (1 min). Closed-world assumption from the fact checking notes: unseen facts count as false. "
         "Recomputing exact confidence with validation and test edges shows a gap of about 0.07-0.10 on the two "
         "small, dense graphs, and almost nothing on the large ones, where held-out splits are tiny.")

# 12 link prediction --------------------------------------------------------------------
s = prs.slides.add_slide(BLANK); bg(s, WHITE)
title(s, "Bias-corrected confidence matches exact link prediction", "Course protocol: ConfS for tail, ConfO for head queries; filtered realistic ranks; test split")
chip(s, 12.05, 0.45, "C3", color=YELLOW)
lpg = [g for g in GRAPHS if g in set(lp.graph)]
rows = []
for g in lpg:
    d = lp[lp.graph == g].set_index("method")
    tr = d.loc["TransE (course export)"] if "TransE (course export)" in d.index else None
    rows.append([GLABEL[g], f"{d.loc['exact', 'mrr']:.3f}", f"{d.loc['naive_heur', 'mrr']:.3f}",
                 f"{d.loc['ht_heur', 'mrr']:.3f}", f"{d.loc['snis_cs', 'mrr']:.3f}",
                 f"{tr['mrr']:.3f}" if tr is not None else "–",
                 f"{d.loc['exact', 'amr']:.2f}", f"{tr['amr']:.2f}" if tr is not None else "–"])
table(s, 0.6, 1.85, 8.6, 0.5 + 0.48 * len(rows),
      ["Graph", "Exact", "Paper", "HT", "Ours (CS)", "TransE", "AMR rules", "AMR TransE"], rows,
      col_w=[1.4, 0.95, 0.95, 0.95, 1.1, 1.0, 1.1, 1.15], size=13)
text(s, 0.6, 2.5 + 0.48 * len(rows), 8.6, 0.5, "MRR unless marked; AMR = adjusted mean rank (1 = perfect, 0 = random).",
     size=12, color=MUTED)
stat(s, 9.6, 1.9, 3.2, "0.827 → 0.867", "CoDEx-M AMR: paper estimate vs Horvitz–Thompson (exact 0.869)", color=AQUA, big_size=30)
bullets(s, 9.6, 3.55, 3.3, 3.2, [
    [("C3 did not pay off: ", {"bold": True}), ("ranking-aware stopping used 1.5–1.9× more attempts", {})],
    [("Rules beat the course TransE ", {"bold": True}), ("export by a wide margin (AMR 0.62–0.95 vs 0.10–0.46)", {})],
], size=14)
footer(s, 12, "Samuel")
notes(s, "SAMUEL (1.5 min). Following the class evaluation protocol: tail queries scored with ConfS, head queries "
         "with ConfO, max aggregation, filtered realistic ranks, MR/MRR/H@k/AMR. All sampled confidences give the "
         "same MRR as exact within 0.004 on Nations, UMLS and WN18RR. On CoDEx-M, where the bias is largest, the "
         "paper's estimate drops MRR from 0.207 to 0.196 and AMR from 0.869 to 0.827; HT and our estimator recover "
         "the exact values. Ranking-aware stopping (C3) did not save "
         "attempts: the top-20 rules of a relation rarely separate before their intervals are narrow anyway. "
         "The course TransE ranks are much weaker on these splits.")

# 13 worked / didn't -----------------------------------------------------------------------
s = prs.slides.add_slide(BLANK); bg(s, WHITE)
title(s, "What worked, and what did not")
good = ["Horvitz–Thompson: unbiased, 3–15× lower RMSE, no extra walks",
        "Anytime-valid sequence: 98.4–100% coverage on all 7 graphs",
        "Edge-start walks: 30–62% fewer attempts",
        "Exact truth verified twice: brute force (1,200) and Neo4j (210)",
        "Corrected confidence recovers exact link prediction (CoDEx-M AMR 0.867 vs 0.827)"]
bad = ["C3 ranking-aware stopping: 1.5–1.9× more attempts",
       "Degree-based weight bound is loose: 5–29% of runs hit the budget",
       "Class Hoeffding n: misses in 13–21%; never fires below 738 pairs",
       "Largest rules (> 2·10⁷ paths) excluded from ground truth",
       "Cypher 15–50× slower than sparse joins for exact counts"]
for col, (hd, items, c, mark) in enumerate([("Worked well", good, AQUA, "✓"), ("Did not work well", bad, RED, "✗")]):
    x = 0.6 + col * 6.2
    box(s, x, 1.45, 5.9, 5.3, fill=LIGHT, name=f"Column {hd}")
    text(s, x + 0.3, 1.6, 5.3, 0.5, hd, size=20, bold=True, font=HEAD, color=c)
    for i, it in enumerate(items):
        yy = 2.3 + i * 0.86
        o = s.shapes.add_shape(MSO_SHAPE.OVAL, Inches(x + 0.3), Inches(yy), Inches(0.42), Inches(0.42))
        o.fill.solid(); o.fill.fore_color.rgb = c; o.line.fill.background()
        tf = o.text_frame; tf.margin_left = tf.margin_right = tf.margin_top = tf.margin_bottom = 0
        p = tf.paragraphs[0]; p.alignment = PP_ALIGN.CENTER
        r = p.add_run(); r.text = mark; r.font.size = Pt(14); r.font.bold = True; r.font.color.rgb = WHITE
        text(s, x + 0.9, yy - 0.04, 4.8, 0.8, it, size=15, color=INK)
footer(s, 13, "Samuel")
notes(s, "SAMUEL (1.5 min). Be explicit about the negatives: C3 did not save samples; the weight bound is the main "
         "weakness (degree-based, loose on hub rules, so some runs never reach the target width); the class Hoeffding "
         "bound is only valid for uniform draws; and ground truth excludes the largest rules, exactly where sampling "
         "matters most. The positives: unbiased estimation for free, and coverage that holds everywhere.")

# 14 next steps & roles ---------------------------------------------------------------------
s = prs.slides.add_slide(BLANK); bg(s, INK)
text(s, 0.8, 0.6, 11.5, 0.9, "Next: a tighter bound and a short paper", size=34, bold=True, font=HEAD, color=WHITE)
steps = ["Prove unbiasedness of the pair-level Horvitz–Thompson estimator and coverage of the sequence",
         "Replace max-degree weight bounds with degree-aware ones to cut budget hits",
         "Evaluate on rules too large for an exact join, the case sampling exists for",
         "Target: graph-data workshop (e.g. GRADES-NDA) or a CIKM / ESWC short paper"]
for i, t in enumerate(steps):
    chip(s, 0.8, 1.75 + i * 0.8, str(i + 1), color=AQUA, w=0.45)
    text(s, 1.45, 1.75 + i * 0.8, 10.8, 0.6, t, size=17, color=WHITE)
roles = [("Akanksha Garg", "data, rule mining, exact confidence, Neo4j, closed-world study"),
         ("Vedant Tolia", "walk sampler, π(x,y), Horvitz–Thompson, heuristic and Hoeffding stops"),
         ("Samuel Whitney", "confidence sequences, ranking-aware stopping, link prediction, plots")]
for i, (n, r) in enumerate(roles):
    x = 0.8 + i * 4.0
    box(s, x, 5.3, 3.75, 1.45, fill=RGBColor(0x22, 0x33, 0x55), name=f"Role {n}")
    text(s, x + 0.2, 5.4, 3.4, 0.45, n, size=16, bold=True, color=WHITE)
    text(s, x + 0.2, 5.85, 3.4, 0.9, r, size=13, color=RGBColor(0xC9, 0xD6, 0xE8))
notes(s, "SAMUEL (1 min). Close with the publication path and the team split. Invite questions.")

# 15 references ------------------------------------------------------------------------------
s = prs.slides.add_slide(BLANK); bg(s, WHITE)
title(s, "References")
refs_class = ["C. R. Rivero. Subgraph matching. CSCI 723 notes.",
              "C. R. Rivero. Fact checking. CSCI 723 notes.",
              "C. R. Rivero. Estimations. CSCI 723 notes.",
              "C. R. Rivero. Fact checking evaluation. CSCI 723 notes.",
              "S. Tiwari, I. Bansal, C. R. Rivero. Revisiting the evaluation protocol of KG completion methods for link prediction. WWW 2021.",
              "L. Galárraga et al. Fast rule mining in ontological knowledge bases with AMIE+. VLDB J. 2015.",
              "A. Bordes et al. Translating embeddings for modeling multi-relational data (TransE). NIPS 2013.",
              "T. Safavi, D. Koutra. CoDEx. EMNLP 2020."]
refs_other = ["C. Meilicke et al. Anytime bottom-up rule learning for large-scale KG completion. VLDB J. 2024.",
              "C. Meilicke et al. Anytime bottom-up rule learning for KG completion (AnyBURL). IJCAI 2019.",
              "D. G. Horvitz, D. J. Thompson. Sampling without replacement from a finite universe. JASA 1952.",
              "I. Waudby-Smith, A. Ramdas. Estimating means of bounded random variables by betting. JRSS-B 2024.",
              "S. R. Howard et al. Time-uniform, nonparametric, nonasymptotic confidence sequences. Ann. Stat. 2021.",
              "E. B. Wilson. Probable inference, the law of succession, and statistical inference. JASA 1927."]
text(s, 0.6, 1.3, 6.0, 0.4, "Course material", size=16, bold=True, color=AQUA)
bullets(s, 0.6, 1.75, 6.0, 5.0, refs_class, size=12, after=5)
text(s, 6.9, 1.3, 5.9, 0.4, "Other sources", size=16, bold=True, color=AQUA)
bullets(s, 6.9, 1.75, 5.9, 5.0, refs_other, size=12, after=5)
footer(s, 15, "all")
notes(s, "Reference slide; no narration needed.")

prs.save(OUT)
print("wrote", OUT)
