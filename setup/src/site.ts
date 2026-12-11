import featuresMd from "@docs/02-features.md?raw";
import storeMd from "@docs/03-store-key.md?raw";
import changelogMd from "@docs/04-changelog.md?raw";
import { installerPanel, PUBLIC } from "./main";
import { sections } from "./md";
import "./style.css";

// docs/media/*.jpg, bundled; docs refer to them as media/<name>
const media = import.meta.glob("@docs/media/*.jpg", { eager: true, query: "?url", import: "default" }) as Record<string, string>;
const img = (src: string) => Object.entries(media).find(([k]) => k.endsWith("/" + src.replace(/^media\//, "")))?.[1] ?? src;

let panel: HTMLElement | undefined;
const JAPP_GUIDE = "https://japp.cloud/th/tutorial/?car=c5shs&device=phone";
const app = document.getElementById("app")!;

// Public repo of a GitHub Pages project site (<owner>.github.io/<repo>/), null elsewhere (owner's own setup page).
const repo = location.hostname.endsWith(".github.io") ? `https://github.com/${location.hostname.split(".")[0]}/${location.pathname.split("/")[1]}` : null;

const h = (html: string) => { const t = document.createElement("template"); t.innerHTML = html.trim(); return t.content; };
const icon = {
  arrow: '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M5 12h14M13 6l6 6-6 6"/></svg>',
  out: '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M14 4h6v6M20 4l-9 9M18 14v5a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1V7a1 1 0 0 1 1-1h5"/></svg>',
  check: '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M5 12.5l4.5 4.5L19 7.5"/></svg>',
  back: '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M19 12H5M11 6l-6 6 6 6"/></svg>',
};

type Device = "phone" | "pc";
type Model = "ultimate" | "unsure";
const store = {
  get step() { return Math.min(Math.max(Number(localStorage.getItem("c5.step") ?? 0) || 0, 0), STEPS.length - 1); },
  set step(n: number) { localStorage.setItem("c5.step", String(n)); },
  get device(): Device { return localStorage.getItem("c5.device") === "pc" ? "pc" : "phone"; },
  set device(d: Device) { localStorage.setItem("c5.device", d); },
  get model(): Model | null { const m = localStorage.getItem("c5.model"); return m === "ultimate" || m === "unsure" ? m : null; },
  set model(m: Model) { localStorage.setItem("c5.model", m); },
};

type Step = { th: string; en: string; body: (d: Device) => string; extra?: () => Node };
const fig = (src: string, cap: string) => `<figure><img src="${img(src)}" alt="${cap}" loading="lazy"><figcaption>${cap}</figcaption></figure>`;

const modelChoice = () => `
  <p><b>รถรุ่นไหน?</b></p>
  <div class="seg" role="group" aria-label="รุ่นรถ">
    <button data-model="ultimate" aria-pressed="${store.model === "ultimate"}">Ultimate 2024–25</button>
    <button data-model="unsure" aria-pressed="${store.model === "unsure"}">Max / ไม่แน่ใจ</button>
  </div>
  <p>${store.model === "ultimate"
    ? "ผู้พัฒนาทดสอบกับ Ultimate ปี 2024–25 ที่แสดง Version 1.0"
    : "Max และรถรุ่นอื่นยังไม่ได้ทดสอบ ให้เทียบเมนูและ Version บนจอรถกับคู่มือ JApp ก่อนดำเนินการ"}</p>`;

const jappLink = () => `<a class="primary ext" href="${JAPP_GUIDE}" target="_blank" rel="noopener noreferrer">เปิดคู่มือ JApp ในแท็บใหม่ ${icon.out}</a>
  <p class="fine">กลับมาแท็บนี้เพื่อทำต่อจากขั้นเดิม</p>`;

const STEPS: Step[] = [
  {
    th: "เตรียมอุปกรณ์", en: "Prepare",
    body: (d) => `
      <p>ติดตั้งครั้งแรกต้องเสียบสายเข้ารถครั้งเดียว หลังจากนั้นแอปอัปเดตเอง</p>
      ${modelChoice()}
      <div class="seg" role="group" aria-label="ใช้อะไรติดตั้ง">
        <button data-device="phone" aria-pressed="${d === "phone"}">มือถือ Android</button>
        <button data-device="pc" aria-pressed="${d === "pc"}">คอม Windows / Mac</button>
      </div>
      <ul class="kit">
        ${d === "phone"
          ? `<li><b>มือถือ Android</b> ที่รองรับ OTG และมี Chrome</li><li><b>หัวแปลง OTG</b> Type-C (ตัวผู้) → USB-A (ตัวเมีย)</li>`
          : `<li><b>คอม Windows 10/11 หรือ Mac</b> ที่มี Chrome หรือ Edge (Firefox, Safari ใช้ไม่ได้)</li><li>คอมมีแต่ช่อง Type-C: ใช้<b>หัวแปลง</b> Type-C → USB-A</li>`}
        <li><b>สาย USB-A ↔ USB-A แบบส่งข้อมูลได้</b> สายชาร์จอย่างเดียวใช้ไม่ได้</li>
        <li><b>บัญชี Google</b> ไว้ล็อกอินใน microG หลังติดตั้ง</li>
      </ul>
      <div class="figs pair">${fig("media/kit-cable.jpg", "สาย USB-A ↔ USB-A (ตัวผู้ทั้งสองด้าน)")}${d === "phone" ? fig("media/kit-otg.jpg", "หัวแปลง OTG Type-C → USB-A") : ""}</div>
      <p class="warn">ใช้มือถือ Android หรือคอมพิวเตอร์เพื่อติดตั้ง</p>`,
  },
  {
    th: "ก่อนเสียบสาย", en: "Before you plug in",
    body: () => `
      <ol><li>ที่จอรถ <b>ปิด Bluetooth</b></li><li>ยกเลิกการจับคู่มือถือทุกเครื่องในจอรถ</li></ol>
      <p>ช่องที่ใช้คือ <b>USB-A ช่องเดียวกับ CarPlay / Android Auto</b> ช่อง USB-C ในรถชาร์จได้อย่างเดียว</p>`,
  },
  {
    th: "เข้าเมนูวิศวกรรม", en: "Engineering menu",
    body: () => `
      ${store.model !== "ultimate" ? `<p>ภาพนี้มาจาก Ultimate ปี 2024–25 ถ้าหน้าจอรถต่างจากภาพ ให้เทียบกับคู่มือ JApp ก่อนทำต่อ</p>${jappLink()}` : ""}
      <ol>
        <li>ที่จอรถ เปิด <b>ตั้งค่า → ระบบ</b></li>
        <li>กด<b>รูปเฟืองด้านซ้าย</b>หลาย ๆ ครั้ง จนเข้าหน้า <code>工程模式</code> (ภาษาจีน)</li>
        <li>กดปุ่มขวาล่างสุด <code>加密项</code> จะขึ้นกล่องใส่รหัส</li>
      </ol>
      <p><a href="https://japp.cloud/th/community/omoda-c5-engineering-menu/" target="_blank" rel="noopener noreferrer">ดูภาพเมนู OMODA C5 ในคู่มือ JApp</a></p>
      ${fig("media/adb-2.jpg", "ปุ่ม 加密项 ขวาล่าง")}
      <details><summary>ดูวิดีโอทั้งขั้นตอน</summary><video controls preload="none" poster="${img("media/adb-1.jpg")}" src="adb-switch.mp4"></video></details>`,
  },
  {
    th: "ใส่รหัส 6 ตัว", en: "Password",
    body: () => `
      ${modelChoice()}
      ${store.model === "ultimate"
        ? `<p>ถ้ากล่องรหัสบนจอรถเขียน <code>Version 1.0</code> ให้เลือก Version 1.0 ในคู่มือ JApp แล้วทำตามคำแนะนำสำหรับหน้าจอนั้น ถ้า Version ต่างออกไป ให้ใช้ Version ที่จอรถแสดง</p>`
        : `<p>เทียบกล่องรหัสและบรรทัด <code>Version</code> บนจอรถกับคู่มือ JApp ถ้าเมนูหรือ Version ไม่ตรงกับคู่มือ ให้หยุดที่ขั้นนี้</p>`}
      ${fig("media/adb-3.jpg", "ตัวอย่างกล่องรหัสของ Ultimate 2024–25")}
      ${jappLink()}
      <details><summary>ใช้ Max หรือหน้าจอไม่เหมือนรูป ต้องเลือกอะไร?</summary><p>ดูบรรทัด Version ในกล่องบนจอรถ รุ่น Max ยังไม่ได้ยืนยัน ถ้าหาบรรทัดนี้ไม่เจอ ให้เทียบภาพกับ <a href="https://japp.cloud/th/community/omoda-c5-engineering-menu/" target="_blank" rel="noopener noreferrer">คู่มือ OMODA C5</a> ก่อนทำต่อ</p></details>
      <details><summary>ถ้าจอรถไม่รับรหัส</summary><p>ตรวจว่าเลือก Version ตรงกับจอ แล้วดู <a href="https://japp.cloud/th/community/jaecoo-engineering-menu-password/" target="_blank" rel="noopener noreferrer">คำถามเรื่องรหัสของ JApp</a></p></details>`,
  },
  {
    th: "เปิด ADB Switch", en: "ADB on",
    body: () => `
      ${store.model !== "ultimate" ? `<p>ทำต่อเมื่อจอรถแสดงเมนูตรงกับคู่มือ JApp หากไม่มีเมนูนี้ ให้หยุดที่ขั้นนี้</p>` : ""}
      <ol>
        <li>กด <code>ADB SWITCH</code></li>
        <li>หาแถว <code>Adb Switch</code></li>
        <li>กด <code>Open</code></li>
      </ol>
      <div class="figs">${fig("media/adb-4.jpg", "ADB SWITCH")}${fig("media/adb-5.jpg", "แถว Adb Switch")}${fig("media/adb-6.jpg", "เลือก Open")}</div>
      <p class="warn">ในหน้านี้ใช้แค่ 加密项 กับ ADB SWITCH อย่ากดปุ่มอื่น</p>`,
  },
  {
    th: "เสียบสายและติดตั้ง", en: "Install",
    body: (d) => `
      ${d === "phone"
        ? `<p>เสียบ<b>ตามลำดับนี้</b> ไม่งั้นมือถือไม่เห็นรถ</p><ol><li>หัวแปลง OTG เข้ามือถือ (เปล่า ๆ ก่อน)</li><li>สายเข้าช่อง CarPlay / Android Auto ของรถ</li><li>ปลายสายอีกด้านเข้าหัวแปลง</li></ol>`
        : `<ol><li>เสียบสายจากคอมเข้าช่อง CarPlay / Android Auto ของรถ</li><li>ถ้าเคยใช้ adb ในคอม ปิดก่อน (<code>adb kill-server</code>)</li></ol>`}
      <ol start="${d === "phone" ? 4 : 3}">
        <li>กด <b>เชื่อมต่อรถ</b> แล้วเลือกรถในรายการ</li>
        <li>ที่จอรถขึ้น <i>Allow USB debugging?</i> ติ๊ก <b>Always allow</b> แล้วกด <b>Allow</b></li>
        <li>กด <b>ติดตั้ง</b> รอประมาณ 1 นาที จนขึ้น <code>✓ ติดตั้งแล้ว</code> สิทธิ์ต่าง ๆ ให้เองหลังติดตั้ง</li>
        <li>ถ้าต้องการซ่อนแผนที่เดิม ให้เสียบสายไว้แล้วกด <b>ตั้งสิทธิ์ซ่อนแผนที่เดิม</b> จากนั้นถอดสายได้</li>
      </ol>
      <details><summary>กด “เชื่อมต่อรถ” แล้วรายการว่าง?</summary>
        <ol>
          <li>เช็กสายก่อน: ใช้สาย USB-A ที่ส่งข้อมูลได้ เสียบช่องเดียวกับ CarPlay / Android Auto ของรถ ถ้าสายชาร์จได้แต่ไม่มีอุปกรณ์ขึ้น ให้ลองสายข้อมูลเส้นอื่น</li>
          <li>${d === "phone" ? "ถอดสาย แล้วเสียบหัว OTG เข้ามือถือก่อน ต่อสายเข้ารถ จากนั้นค่อยต่อปลายสายเข้าหัว OTG" : "ปิดโปรแกรมหรือแท็บอื่นที่กำลังเชื่อมต่อรถผ่าน USB แล้วลองเชื่อมต่อจากหน้านี้อีกครั้ง"}</li>
          <li>เปิดจอรถไว้ ตรวจว่า Bluetooth ปิดและ ADB Switch อยู่ที่ Open แล้วกด <b>เชื่อมต่อรถ</b> อีกครั้ง เมื่อเลือกรถได้ ให้กด <b>Allow</b> บนจอรถ</li>
        </ol>
        <a href="https://japp.cloud/th/community/webusb-car-not-found/" target="_blank" rel="noopener noreferrer">ดูวิธีแก้เมื่อ WebUSB ไม่พบรถในคู่มือ JApp</a>
      </details>`,
    extra: () => (panel ??= installerPanel()), // one panel: keeps the USB connection across re-renders
  },
  {
    th: "เปิดครั้งแรก", en: "First run",
    body: () => `
      <ol>
        <li>เปิดแอป <b>C5 App</b> ในรถ</li>
        <li>แท็บ <b>ระบบ</b>: ถ้ามีปุ่ม <code>Notification access</code> หรือ <code>Overlay permission</code> กดแล้วเปิดสิทธิ์ให้ C5 App จนขึ้น <code>✓ สิทธิ์ครบ</code></li>
        <li><b>ต่อ Wi-Fi ก่อนเปิดร้าน</b> เปิดฮอตสปอตมือถือหรือ Pocket Wi-Fi แล้วไปที่ C5 App → ระบบ → <b>เลือก Wi-Fi</b> แตะชื่อเครือข่าย ใส่รหัสแล้วกด <b>บันทึก</b> รอให้จอรถแสดงชื่อเครือข่ายที่เชื่อมต่อ</li>
        <li>ระบบ → <b>เปิดร้าน</b>: ติดตั้ง <b>microG</b> ก่อน เปิดแล้วล็อกอินบัญชี Google จากนั้นติดตั้ง Google Maps และ YouTube</li>
        <li>ตั้งภาษา Google Maps เป็น<b>ภาษาไทย</b> (การ์ดเลี้ยวอ่านระยะทางภาษาไทยเท่านั้น)</li>
        <li><b>ซ่อนแผนที่เดิมของรถ (ไม่บังคับ)</b> หลังตั้งสิทธิ์ในหน้าเว็บติดตั้ง ให้เปิด C5 App → ระบบ → <b>ซ่อนแผนที่เดิมของรถ</b> ปิดสวิตช์เดิมเพื่อแสดงแผนที่อีกครั้ง</li>
      </ol>
      <p>ถ้ารีสตาร์ทจอรถแล้วเชื่อมต่อไม่ได้ เปิด ADB Switch → Open ใหม่ (ขั้นที่ 5)</p>
      <div class="onward"><a href="#/features">ดูฟีเจอร์และวิธีใช้ ${icon.arrow}</a><a href="#/store">เปิดร้าน C5 ${icon.arrow}</a></div>`,
  },
];

const header = (route: string) => `
  <header class="bar">
    <a class="brand" href="#/">C5 App</a>
    <nav aria-label="เมนู">
      <a href="#/install" ${route === "install" ? 'aria-current="page"' : ""}>ติดตั้ง</a>
      <a href="#/features" ${route === "features" ? 'aria-current="page"' : ""}>ฟีเจอร์</a>
      <a href="#/store" ${route === "store" ? 'aria-current="page"' : ""}>เปิดร้าน C5</a>
    </nav>
  </header>`;

const footer = () => `
  <footer>
    <p>ทดสอบบน Omoda C5 ที่ขายในไทย รุ่นหรือซอฟต์แวร์อื่นไม่รับประกันว่าใช้ได้ ใช้ด้วยความเสี่ยงของคุณเอง</p>
    <p>วิธีเปิด ADB และตัวคำนวณรหัส: ขอบคุณ <a href="https://japp.cloud/th/tutorial/" target="_blank" rel="noopener">JApp</a>
      ${repo ? ` · <a href="${repo}" target="_blank" rel="noopener">โค้ด (GPL-3.0)</a> · <a href="${repo}/releases" target="_blank" rel="noopener">ทุกเวอร์ชัน</a> · <a href="${repo}/issues" target="_blank" rel="noopener">ติดต่อผู้พัฒนา / แจ้งปัญหา</a>` : ""}</p>
  </footer>`;

/** A station on the line: passed / current / ahead. */
const station = (i: number, s: { th: string; en: string }, state: "done" | "cur" | "next", tag: "button" | "div" = "button") =>
  `<${tag} class="stn ${state}" ${tag === "button" ? `data-go="${i}"` : ""} ${state === "cur" ? 'aria-current="step"' : ""}>
    <span class="dot">${state === "done" ? icon.check : ""}</span>
    <span class="nm"><b>${s.th}</b><small>${s.en}</small></span>
  </${tag}>`;

function home() {
  const feats = sections(featuresMd, img).sections.map((s) => s.title);
  return `
    <section class="hero">
      <h1>C5 App</h1>
      <p class="lead">แอปเสริมจอกลาง Omoda C5: แผนที่และการ์ดเลี้ยวบนหน้าปัด ปิด DMS เอง ท่าปัดสั่งแอร์ และอีกหลายอย่าง</p>
      <a class="primary" href="#/install">เริ่มติดตั้ง ${icon.arrow}</a>
      <a class="ghost" href="#/store">เปิดร้าน C5 ${icon.arrow}</a>
      <p class="fine">ใช้มือถือ Android หรือคอม กับสาย USB หนึ่งเส้น ติดตั้งครั้งเดียว อัปเดตเอง</p>
    </section>
    <section class="now" id="now" hidden>
      <div class="card" id="ver"></div>
      <div class="card" id="apps"></div>
    </section>
    <section class="route">
      <h2>เส้นทางติดตั้ง</h2>
      <div class="line">${STEPS.map((s, i) => station(i, s, i < store.step ? "done" : i === store.step ? "cur" : "next")).join("")}</div>
    </section>
    <section class="route">
      <h2>ทำอะไรได้บ้าง</h2>
      <div class="line">${feats.map((t, i) => `<a class="stn next" href="#/features/${i}"><span class="dot"></span><span class="nm"><b>${t}</b></span></a>`).join("")}</div>
    </section>`;
}

const esc = (t: string) => t.replace(/[&<>"]/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;" })[c]!);
// Gregorian year: the changelog and the rest of the site write 2026, not the Thai default 2569.
const thDate = (iso: string) => new Date(iso).toLocaleDateString("th-TH-u-ca-gregory", { day: "numeric", month: "short", year: "numeric" });

/** Home: latest C5 App version (api/version.json, written by the release) and the store list (store proxy /store-list). */
async function fillNow() {
  const get = (u: string) => fetch(u, { cache: "no-cache" }).then((r) => (r.ok ? r.json() : null)).catch(() => null);
  const [v, apps] = await Promise.all([get("api/version.json"), __STORE_BASE__ ? get(`${__STORE_BASE__}/store-list`) : null]);
  const ver = document.getElementById("ver"), list = document.getElementById("apps");
  if (!ver || !list) return; // left the home page meanwhile
  if (v?.versionName) ver.innerHTML = `<h2>C5 App รุ่นล่าสุด</h2><p class="big">${esc(String(v.versionName))}</p>
    <p><a href="#/changelog">มีอะไรใหม่</a> · <a href="api/apk" download="c5-app-${esc(String(v.versionName))}.apk">ดาวน์โหลด APK</a>${repo ? ` · <a href="${repo}/releases" target="_blank" rel="noopener">ทุกเวอร์ชัน</a>` : ""}</p>`;
  if (Array.isArray(apps) && apps.length) list.innerHTML = `<h2>แอปในร้าน C5</h2><ul class="apps">${
    apps.map((a: { name: string; versionName: string; bytes: number; updated: string | null }) =>
      `<li><b>${esc(a.name)}</b><span>${esc(a.versionName)}</span><small>${[a.bytes ? Math.round(a.bytes / 1048576) + " MB" : "", a.updated ? "อัปเดต " + thDate(a.updated) : ""].filter(Boolean).join(" · ")}</small></li>`).join("")
  }</ul><p class="fine">ลงจากในรถ: C5 App → ระบบ → เปิดร้าน</p>`;
  ver.hidden = !ver.innerHTML; list.hidden = !list.innerHTML;
  document.getElementById("now")!.hidden = !ver.innerHTML && !list.innerHTML;
}

function install() {
  const cur = store.step, d = store.device;
  return `
    <section class="page">
      <h1>ติดตั้ง C5 App</h1>
      <p class="lead">สำหรับ Omoda C5 ที่ขายในไทย · ${STEPS.length} สถานี อยู่ที่สถานี ${cur + 1}</p>
      <div class="line ride">
        ${STEPS.map((s, i) => i === cur
          ? `<div class="stop">${station(i, s, "cur", "div")}<div class="platform" id="platform">${s.body(d)}<div id="extra"></div>
              <div class="move">${i > 0 ? `<button class="ghost" data-go="${i - 1}">${icon.back} ก่อนหน้า</button>` : "<span></span>"}
              ${i < STEPS.length - 1 ? `<button class="primary" data-go="${i + 1}">ถัดไป: ${STEPS[i + 1].th} ${icon.arrow}</button>` : ""}</div></div></div>`
          : station(i, s, i < cur ? "done" : "next")).join("")}
      </div>
    </section>`;
}

function doc(md: string, cls: string) {
  const d = sections(md, img);
  return `
    <section class="page ${cls}">
      <h1>${d.title}</h1>
      <div class="lead">${d.intro}</div>
      <div class="line read">${d.sections.map((s, i) => `
        <article class="stop" id="s${i}">
          <div class="stn next"><span class="dot"></span><span class="nm"><b>${s.title}</b></span></div>
          <div class="platform">${s.html}</div>
        </article>`).join("")}
      </div>
    </section>`;
}

function render() {
  const [requested = "", sub] = location.hash.replace(/^#\/?/, "").split("/");
  const route = requested === "key" ? "store" : requested;
  const page = route === "install" ? install() : route === "features" ? doc(featuresMd, "features") : route === "store" ? doc(storeMd, "store") : route === "changelog" ? doc(changelogMd, "changelog") : home();
  app.replaceChildren(h(header(route) + `<div class="wrap">${page}</div>` + footer()));
  if (route === "install") {
    const extra = STEPS[store.step].extra;
    if (extra) document.getElementById("extra")!.append(extra());
  }
  if (document.getElementById("now")) void fillNow();
  document.title = { install: "ติดตั้ง", features: "ฟีเจอร์", store: "เปิดร้าน C5", changelog: "มีอะไรใหม่" }[route] ? `${{ install: "ติดตั้ง", features: "ฟีเจอร์", store: "เปิดร้าน C5", changelog: "มีอะไรใหม่" }[route as "install"]} · C5 App` : "C5 App · แอปเสริมจอกลาง Omoda C5";
  if (sub) document.getElementById("s" + sub)?.scrollIntoView();
}

app.addEventListener("click", (e) => {
  const t = (e.target as HTMLElement).closest<HTMLElement>("[data-go],[data-device],[data-model]");
  if (!t) return;
  if (t.dataset.model) {
    store.model = t.dataset.model as Model;
    render();
    app.querySelector<HTMLElement>(`[data-model="${store.model}"]`)?.focus({ preventScroll: true });
    return;
  }
  if (t.dataset.device) { store.device = t.dataset.device as Device; render(); return; }
  store.step = Number(t.dataset.go);
  if (location.hash.startsWith("#/install")) { render(); document.querySelector(".stop")?.scrollIntoView({ block: "start" }); }
  else location.hash = "#/install";
});
addEventListener("hashchange", () => { render(); if (!location.hash.split("/")[2]) scrollTo(0, 0); });
render();
if (!PUBLIC) document.documentElement.dataset.owner = "1";
