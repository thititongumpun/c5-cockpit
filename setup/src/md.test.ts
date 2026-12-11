import { describe, expect, it } from "vitest";
import { block, inline, sections } from "./md";

describe("md", () => {
  it("inline: code, bold, external links, docs links become text, html escaped", () => {
    expect(inline("กด `ติดตั้ง` **ก่อน** <b>")).toBe("กด <code>ติดตั้ง</code> <b>ก่อน</b> &lt;b&gt;");
    expect(inline("[JApp](https://japp.cloud/th/)")).toBe('<a href="https://japp.cloud/th/" target="_blank" rel="noopener">JApp</a>');
    expect(inline("[ฟีเจอร์](02-features.md)")).toBe("ฟีเจอร์");
    expect(inline("`a **b**`")).toBe("<code>a **b**</code>");
  });
  it("inline: images go through the mapper", () => {
    expect(inline("![รูป](media/a.jpg)", (s) => "/x/" + s)).toBe('<img alt="รูป" src="/x/media/a.jpg" loading="lazy">');
  });
  it("block: nested list, paragraph, photo placeholder dropped", () => {
    const h = block(["- **ทำอะไร:** A", "- ตั้งค่า:", "  - `x`: y", "  - z", "- ท้าย", "", "> [รูป: ไม่ต้องโชว์]", "ย่อหน้า", "ต่อ"]);
    expect(h).toBe("<ul><li><b>ทำอะไร:</b> A</li><li>ตั้งค่า:<ul><li><code>x</code>: y</li><li>z</li></ul></li><li>ท้าย</li></ul><p>ย่อหน้า ต่อ</p>");
  });
  it("block: ordered list with an indented image in an item", () => {
    expect(block(["1. กด", "", "   ![a](m.jpg)", "2. ต่อ"])).toBe('<ol><li>กด <img alt="a" src="m.jpg" loading="lazy"></li><li>ต่อ</li></ol>');
  });
  it("block: an image alone on its line is a figure with the alt as caption", () => {
    expect(block(["ข้อความ", "", "![หน้า <จอ>](m.jpg)"])).toBe('<p>ข้อความ</p><figure><img alt="หน้า &lt;จอ&gt;" src="m.jpg" loading="lazy"><figcaption>หน้า &lt;จอ&gt;</figcaption></figure>');
  });
  it("sections split on ##, title and intro kept", () => {
    const d = sections("# ชื่อ\n\nนำ\n\n## หนึ่ง\n- a\n## สอง\nข้อความ");
    expect(d.title).toBe("ชื่อ");
    expect(d.intro).toBe("<p>นำ</p>");
    expect(d.sections).toEqual([{ title: "หนึ่ง", html: "<ul><li>a</li></ul>" }, { title: "สอง", html: "<p>ข้อความ</p>" }]);
  });
});
