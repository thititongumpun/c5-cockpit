// Tiny Markdown for our own docs/*.md (headings, lists, bold, code, links, images, paragraphs).
// shortcut: no tables, no nested blockquotes, no HTML passthrough; enough for docs/ we write ourselves.

const esc = (s: string) => s.replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;").replace(/"/g, "&quot;");

/** Inline: `code`, **bold**, ![alt](src), [text](href). img(src) maps a docs-relative image to its built URL. */
export function inline(s: string, img: (src: string) => string = (x) => x): string {
  const parts = s.split(/(`[^`]+`)/);
  return parts.map((p) => {
    if (p.startsWith("`") && p.endsWith("`") && p.length > 1) return `<code>${esc(p.slice(1, -1))}</code>`;
    return esc(p)
      .replace(/\*\*([^*]+)\*\*/g, "<b>$1</b>")
      .replace(/!\[([^\]]*)\]\(([^)\s]+)\.mp4\)/g, (_, a, base) => `<video controls muted playsinline preload="none" aria-label="${a}" poster="${esc(img(base + ".jpg"))}" src="${esc(img(base + ".mp4"))}"></video>`)
      .replace(/!\[([^\]]*)\]\(([^)\s]+)\)/g, (_, a, src) => `<img alt="${a}" src="${esc(img(src))}" loading="lazy">`)
      .replace(/\[([^\]]+)\]\((https?:\/\/[^)\s]+)\)/g, '<a href="$2" target="_blank" rel="noopener">$1</a>')
      .replace(/\[([^\]]+)\]\(([^)\s]+)\)/g, "$1"); // links between docs files make no sense on the site
  }).join("");
}

export type Section = { title: string; html: string };

/** Splits a doc into its `## ` sections (the `# ` title and text before the first `## ` go to `intro`). */
export function sections(md: string, img?: (src: string) => string): { title: string; intro: string; sections: Section[] } {
  let title = "";
  const intro: string[] = [];
  const out: { title: string; lines: string[] }[] = [];
  for (const line of md.split("\n")) {
    if (line.startsWith("# ")) title = line.slice(2).trim();
    else if (line.startsWith("## ")) out.push({ title: line.slice(3).trim(), lines: [] });
    else (out.length ? out[out.length - 1].lines : intro).push(line);
  }
  return { title, intro: block(intro, img), sections: out.map((s) => ({ title: s.title, html: block(s.lines, img) })) };
}

/** Block level: paragraphs, - / 1. lists (two-space indent nests), `> [รูป: …]` placeholders dropped, ### small headings. */
export function block(lines: string[], img?: (src: string) => string): string {
  let html = "";
  const stack: { tag: string; indent: number }[] = [];
  let para: string[] = [];
  const flushPara = () => {
    if (!para.length) return;
    const text = para.join(" "), alone = text.match(/^!\[([^\]]+)\]\([^)\s]+\)$/); // an image on its own line = figure, alt is the caption
    html += alone ? `<figure>${inline(text, img)}<figcaption>${esc(alone[1])}</figcaption></figure>` : `<p>${inline(text, img)}</p>`;
    para = [];
  };
  const closeTo = (indent: number) => {
    while (stack.length && stack[stack.length - 1].indent >= indent) html += `</li></${stack.pop()!.tag}>`;
  };
  for (const raw of lines) {
    const m = raw.match(/^(\s*)([-*]|\d+\.)\s+(.*)$/);
    if (m) {
      flushPara();
      const indent = m[1].length, tag = /\d/.test(m[2]) ? "ol" : "ul";
      const top = stack[stack.length - 1];
      if (top && indent < top.indent) closeTo(indent + 1);
      const cur = stack[stack.length - 1];
      if (!cur || indent > cur.indent) { html += `<${tag}><li>`; stack.push({ tag, indent }); }
      else html += `</li><li>`;
      html += inline(m[3], img);
      continue;
    }
    if (/^\s*$/.test(raw)) { flushPara(); continue; }
    if (/^>\s*\[รูป/.test(raw.trim()) || raw.trim() === "---") continue; // photo still to be taken
    if (stack.length && /^\s+\S/.test(raw)) { html += " " + inline(raw.trim(), img); continue; } // continuation / image inside a list item
    closeTo(0);
    if (raw.startsWith("### ")) { flushPara(); html += `<h4>${inline(raw.slice(4), img)}</h4>`; continue; }
    if (raw.startsWith("> ")) { flushPara(); html += `<p class="note">${inline(raw.slice(2), img)}</p>`; continue; }
    para.push(raw.trim());
  }
  flushPara();
  closeTo(0);
  return html;
}
