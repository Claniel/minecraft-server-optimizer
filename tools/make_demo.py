#!/usr/bin/env python3
"""Make the demo files for the website and the README from a real CI run.

  python3 tools/make_demo.py RESULTS_DIR

RESULTS_DIR is an artifact of the CI integration test (scan-1.json,
scan-1.md, console.log, apply-preview.diff, summary.json). Writes:

  docs/sample/report.json, report.md     the first scan, as it came out of CI
  docs/sample/apply-preview.diff         the preview of /advisor apply
  docs/sample/summary.json               what the test checked
  docs/demo.svg                          the chat summary of /advisor scan
  docs/report.html                       the report as a web page

Standard library only.
"""
import html
import json
import os
import re
import shutil
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DOCS = os.path.join(ROOT, "docs")
SAMPLE = os.path.join(DOCS, "sample")

BG = "#101418"
PANEL = "#171d23"
TEXT = "#e6edf3"
MUTED = "#93a1ae"
COLORS = {"[!]": "#ff7b72", "[+]": "#f2cc60", "[?]": "#8ab4f8"}
GREEN = "#7ee787"
AQUA = "#79c0ff"


def chat_lines(console):
    """The chat summary that /advisor scan printed in the console."""
    lines = console.splitlines()
    start = next(i for i, l in enumerate(lines) if l.endswith("Scanning the server. This changes nothing."))
    out = []
    for line in lines[start + 1:]:
        m = re.match(r"^\[[0-9:]+ INFO\]: (.*)$", line)
        if not m:
            continue
        text = m.group(1)
        if text.startswith("[ServerOptimizer]"):
            continue
        out.append(text)
        if text.startswith("Full report:"):
            break
    return out


def svg(lines, title):
    width = max(900, int(48 + 7.9 * max(len(x) for x in lines)))
    line_h = 22
    top = 64
    height = top + line_h * len(lines) + 24
    out = [f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {width} {height}" width="{width}" height="{height}" '
           'role="img" aria-labelledby="t d" '
           'font-family="ui-monospace, SFMono-Regular, Menlo, Consolas, monospace" font-size="14">',
           '<title id="t">/advisor scan in the server console</title>',
           f'<desc id="d">{html.escape(title)}</desc>',
           f'<rect width="{width}" height="{height}" rx="12" fill="{BG}"/>',
           f'<rect x="0" y="0" width="{width}" height="38" rx="12" fill="{PANEL}"/>',
           f'<rect x="0" y="26" width="{width}" height="12" fill="{PANEL}"/>',
           '<circle cx="22" cy="19" r="6" fill="#ff5f57"/><circle cx="42" cy="19" r="6" fill="#febc2e"/>'
           '<circle cx="62" cy="19" r="6" fill="#28c840"/>',
           f'<text x="{width // 2}" y="24" fill="{MUTED}" text-anchor="middle" font-size="13" '
           f'font-family="ui-sans-serif, system-ui, sans-serif">{html.escape(title)}</text>',
           f'<text x="20" y="{top - 6}" fill="{GREEN}">&gt; advisor scan</text>']
    y = top + line_h - 4
    for text in lines:
        parts = []
        marker = text[:3]
        if marker in COLORS:
            parts.append(f'<tspan fill="{COLORS[marker]}">{html.escape(marker)}</tspan>')
            rest = text[3:]
        else:
            rest = text
        rest_html = html.escape(rest)
        rest_html = rest_html.replace("[apply]", f'<tspan fill="{GREEN}">[apply]</tspan>')
        rest_html = re.sub(r"(/advisor [a-z-]+(?: [a-z-]+)?)", rf'<tspan fill="{AQUA}">\1</tspan>', rest_html)
        rest_html = rest_html.replace("[next &gt;]", f'<tspan fill="{AQUA}">[next &gt;]</tspan>')
        rest_html = rest_html.replace("[start script]", f'<tspan fill="{AQUA}">[start script]</tspan>')
        parts.append(f'<tspan fill="{TEXT}">{rest_html}</tspan>')
        out.append(f'<text x="20" y="{y}" xml:space="preserve">{"".join(parts)}</text>')
        y += line_h
    out.append("</svg>")
    return "\n".join(out) + "\n"


# ------------------------------------------------------------ Markdown to HTML

def inline(text):
    parts = re.split(r"(`[^`]+`)", text)
    out = []
    for p in parts:
        if p.startswith("`") and p.endswith("`") and len(p) > 1:
            out.append(f"<code>{html.escape(p[1:-1])}</code>")
            continue
        p = html.escape(p, quote=False)
        p = re.sub(r"\*\*(.+?)\*\*", r"<strong>\1</strong>", p)
        p = re.sub(r"\[([^\]]+)\]\((https?://[^)\s]+)\)", r'<a href="\2">\1</a>', p)
        p = re.sub(r"&lt;(https?://[^&\s]+)&gt;", r'<a href="\1">\1</a>', p)
        out.append(p)
    return "".join(out)


def slug(text):
    return re.sub(r"[^a-z0-9]+", "-", re.sub(r"<[^>]+>", "", text).lower()).strip("-")


def markdown(md):
    lines = md.splitlines()
    out = []
    i = 0
    while i < len(lines):
        line = lines[i]
        if line.startswith("```"):
            lang = line[3:].strip()
            i += 1
            code = []
            while i < len(lines) and not lines[i].startswith("```"):
                code.append(lines[i])
                i += 1
            i += 1
            cls = f' class="language-{html.escape(lang)}"' if lang else ""
            out.append(f"<pre><code{cls}>{html.escape(chr(10).join(code))}</code></pre>")
            continue
        m = re.match(r"^(#{1,4}) (.*)$", line)
        if m:
            level = len(m.group(1))
            text = inline(m.group(2))
            out.append(f'<h{level} id="{slug(m.group(2))}">{text}</h{level}>')
            i += 1
            continue
        if line.startswith("|"):
            rows = []
            while i < len(lines) and lines[i].startswith("|"):
                rows.append([c.strip() for c in lines[i].strip().strip("|").split("|")])
                i += 1
            head, body = rows[0], [r for r in rows[2:]]
            t = ['<div class="table"><table>']
            if any(head):
                t.append("<thead><tr>" + "".join(f"<th>{inline(c)}</th>" for c in head) + "</tr></thead>")
            t.append("<tbody>")
            for r in body:
                t.append("<tr>" + "".join(f"<td>{inline(c)}</td>" for c in r) + "</tr>")
            t.append("</tbody></table></div>")
            out.append("".join(t))
            continue
        if line.startswith("- "):
            items = []
            while i < len(lines) and lines[i].startswith("- "):
                items.append(lines[i][2:])
                i += 1
            out.append("<ul>" + "".join(f"<li>{inline(x)}</li>" for x in items) + "</ul>")
            continue
        if not line.strip():
            i += 1
            continue
        para = []
        while i < len(lines) and lines[i].strip() and not lines[i].startswith(("#", "|", "- ", "```")):
            para.append(lines[i])
            i += 1
        out.append(f"<p>{inline(' '.join(para))}</p>")
    return "\n".join(out)


PAGE = """<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Sample server scan report: Minecraft Server Optimizer</title>
<meta name="description" content="{description}">
<link rel="canonical" href="https://claniel.github.io/minecraft-server-optimizer/report.html">
<meta property="og:type" content="article">
<meta property="og:title" content="Sample server scan report: Minecraft Server Optimizer">
<meta property="og:description" content="{description}">
<meta property="og:url" content="https://claniel.github.io/minecraft-server-optimizer/report.html">
<meta property="og:image" content="https://claniel.github.io/minecraft-server-optimizer/social-preview.png">
<meta name="twitter:card" content="summary_large_image">
<link rel="icon" href="favicon.svg" type="image/svg+xml">
<link rel="stylesheet" href="style.css">
</head>
<body>
<header class="bar"><a class="brand" href="./"><img src="favicon.svg" alt="" width="22" height="22"> ServerOptimizer</a>
<nav><a href="./#install">Install</a><a href="./#commands">Commands</a><a href="report.html">Sample report</a>
<a href="https://github.com/Claniel/minecraft-server-optimizer">GitHub</a></nav></header>
<main class="report">
<p class="note">{note} Download it as <a href="sample/report.md">Markdown</a> or <a href="sample/report.json">JSON</a>,
or see the <a href="sample/apply-preview.diff">apply preview</a> the same run made.</p>
{body}
</main>
<footer><p>MIT licensed. <a href="https://github.com/Claniel/minecraft-server-optimizer">Source on GitHub</a>.</p></footer>
</body>
</html>
"""


def main(argv):
    if len(argv) != 2:
        print(__doc__)
        return 2
    src = argv[1]
    os.makedirs(SAMPLE, exist_ok=True)
    for name, target in (("scan-1.json", "report.json"), ("scan-1.md", "report.md"),
                         ("apply-preview.diff", "apply-preview.diff"), ("summary.json", "summary.json")):
        shutil.copyfile(os.path.join(src, name), os.path.join(SAMPLE, target))
    with open(os.path.join(src, "scan-1.json"), encoding="utf-8") as fh:
        report = json.load(fh)
    with open(os.path.join(src, "console.log"), encoding="utf-8") as fh:
        console = fh.read()
    with open(os.path.join(src, "scan-1.md"), encoding="utf-8") as fh:
        md = fh.read()

    server = report["server"]
    title = f"{server['software']} {server['minecraft']}, Java {report['java']['feature']}, a real CI run"
    with open(os.path.join(DOCS, "demo.svg"), "w", encoding="utf-8") as fh:
        fh.write(svg(chat_lines(console), title))

    s = report["summary"]
    description = (f"A real ServerOptimizer scan of {server['software']} {server['minecraft']} with plugins: "
                   f"{s['critical']} critical, {s['recommended']} recommended and {s['optional']} optional findings, "
                   "each with the reason, the gameplay impact and the exact change.")
    note = (f"This report was written by the plugin in a CI run: {server['software']} {server['minecraft']} in a "
            "container with 2 CPUs and 3 GB of memory, a fresh world with a hopper floor and a crowd of armor stands "
            "built by the test, and five real plugins.")
    with open(os.path.join(DOCS, "report.html"), "w", encoding="utf-8") as fh:
        fh.write(PAGE.format(description=html.escape(description), note=html.escape(note), body=markdown(md)))
    print("wrote docs/demo.svg, docs/report.html and docs/sample/")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
