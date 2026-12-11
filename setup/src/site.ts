import featuresMd from "@docs/02-features.md?raw";
import keyMd from "@docs/03-store-key.md?raw";
import { installerPanel, PUBLIC } from "./main";
import { sections } from "./md";
import "./style.css";

// docs/media/*.jpg, bundled; docs refer to them as media/<name>
const media = import.meta.glob("@docs/media/*.jpg", { eager: true, query: "?url", import: "default" }) as Record<string, string>;
const img = (src: string) => Object.entries(media).find(([k]) => k.endsWith("/" + src.replace(/^media\//, "")))?.[1] ?? src;

let panel: HTMLElement | undefined;
const JAPP_CALC = "https://japp.cloud/th/tutorial/?car=c5shs&device=phone";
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
const store = {
  get step() { return Math.min(Math.max(Number(localStorage.getItem("c5.step") ?? 0) || 0, 0), STEPS.length - 1); },
  set step(n: number) { localStorage.setItem("c5.step", String(n)); },
  get device(): Device { return localStorage.getItem("c5.device") === "pc" ? "pc" : "phone"; },
  set device(d: Device) { localStorage.setItem("c5.device", d); },
};

type Step = { th: string; en: string; body: (d: Device) => string; extra?: () => Node };
const fig = (src: string, cap: string) => `<figure><img src="${img(src)}" alt="${cap}" loading="lazy"><figcaption>${cap}</figcaption></figure>`;

const STEPS: Step[] = [
  {
    th: "เตรียมอุปกรณ์", en: "Prepare",
    body: (d) => `
      <p>ติดตั้งครั้งแรกต้องเสียบสายเข้ารถครั้งเดียว หลังจากนั้นแอปอัปเดตเอง</p>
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
      <p class="warn">iPhone ใช้ติดตั้งครั้งแรกไม่ได้ (ใช้ได้ตอนใส่ store key ทีหลัง)</p>`,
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
      <ol>
        <li>ที่จอรถ เปิด <b>ตั้งค่า → ระบบ</b></li>
        <li>กด<b>รูปเฟืองด้านซ้าย</b>หลาย ๆ ครั้ง จนเข้าหน้า <code>工程模式</code> (ภาษาจีน)</li>
        <li>กดปุ่มขวาล่างสุด <code>加密项</code> จะขึ้นกล่องใส่รหัส</li>
      </ol>
      ${fig("media/adb-2.jpg", "ปุ่ม 加密项 ขวาล่าง")}
      <details><summary>ดูวิดีโอทั้งขั้นตอน</summary><video controls preload="none" poster="${img("media/adb-1.jpg")}" src="adb-switch.mp4"></video></details>`,
  },
  {
    th: "ใส่รหัส 6 ตัว", en: "Password",
    body: (d) => `
      <p>รหัสแต่ละคันไม่เหมือนกัน คำนวณจากตัวเลขในกล่องรหัส ดูบรรทัด <code>Version</code> ในกล่อง แล้วจดเลขตามนี้</p>
      <table class="ver">
        <tr><th>Version</th><th>จดเลขอะไร</th></tr>
        <tr><td>1.0</td><td>productID</td></tr>
        <tr><td>2.0</td><td>productID + ranNum (4 หลัก)</td></tr>
        <tr><td>3.0 / 3.1</td><td>เลขตัวถัง VIN (17 ตัว) + RAND (4 หลัก)</td></tr>
      </table>
      <a class="primary ext" href="${JAPP_CALC}" target="_blank" rel="noopener">เปิดตัวคำนวณรหัสของ JApp ${icon.out}</a>
      <ol>
        <li>ที่หน้า JApp หาตัวคำนวณรหัส เลือก Version ให้ตรงกับในรถ แล้วกรอกเลขที่จด</li>
        <li>ได้รหัส 6 ตัว พิมพ์ลงช่อง <code>密码</code> ในรถ แล้วกดปุ่มซ้าย (ยืนยัน)</li>
      </ol>
      ${fig("media/adb-3.jpg", "ช่อง 密码 ในกล่องรหัส")}
      <p class="warn">อย่าพิมพ์ productID หรือ VIN ลงช่องรหัส · รหัสไม่ผ่าน: ปิดกล่องแล้วเปิดใหม่ จดเลขใหม่ คำนวณอีกครั้ง</p>`,
  },
  {
    th: "เปิด ADB Switch", en: "ADB on",
    body: () => `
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
        <li>ถอดสาย</li>
      </ol>`,
    extra: () => (panel ??= installerPanel()), // one panel: keeps the USB connection across re-renders
  },
  {
    th: "เปิดครั้งแรก", en: "First run",
    body: () => `
      <ol>
        <li>เปิดแอป <b>C5 App</b> ในรถ</li>
        <li>แท็บ <b>ระบบ</b>: ถ้ามีปุ่ม <code>Notification access</code> หรือ <code>Overlay permission</code> กดแล้วเปิดสิทธิ์ให้ C5 App จนขึ้น <code>✓ สิทธิ์ครบ</code></li>
        <li>ระบบ → <code>แอป</code>: ติดตั้ง <b>microG</b> ก่อน เปิดแล้วล็อกอินบัญชี Google จากนั้นติดตั้ง Google Maps และ YouTube</li>
        <li>ตั้งภาษา Google Maps เป็น<b>ภาษาไทย</b> (การ์ดเลี้ยวอ่านระยะทางภาษาไทยเท่านั้น)</li>
      </ol>
      <p>ถ้ารีสตาร์ทจอรถแล้วเชื่อมต่อไม่ได้ เปิด ADB Switch → Open ใหม่ (ขั้นที่ 5)</p>
      <div class="onward"><a href="#/features">ดูฟีเจอร์และวิธีใช้ ${icon.arrow}</a><a href="#/key">ใส่ store key (ไม่บังคับ) ${icon.arrow}</a></div>`,
  },
];

const header = (route: string) => `
  <header class="bar">
    <a class="brand" href="#/">C5 App</a>
    <nav aria-label="เมนู">
      <a href="#/install" ${route === "install" ? 'aria-current="page"' : ""}>ติดตั้ง</a>
      <a href="#/features" ${route === "features" ? 'aria-current="page"' : ""}>ฟีเจอร์</a>
      <a href="#/key" ${route === "key" ? 'aria-current="page"' : ""}>ใส่ key</a>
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
      <p class="fine">ใช้มือถือ Android หรือคอม กับสาย USB หนึ่งเส้น ติดตั้งครั้งเดียว อัปเดตเอง</p>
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
  const [route = "", sub] = location.hash.replace(/^#\/?/, "").split("/");
  const page = route === "install" ? install() : route === "features" ? doc(featuresMd, "features") : route === "key" ? doc(keyMd, "key") : home();
  app.replaceChildren(h(header(route) + `<div class="wrap">${page}</div>` + footer()));
  if (route === "install") {
    const extra = STEPS[store.step].extra;
    if (extra) document.getElementById("extra")!.append(extra());
  }
  document.title = { install: "ติดตั้ง", features: "ฟีเจอร์", key: "ใส่ store key" }[route] ? `${{ install: "ติดตั้ง", features: "ฟีเจอร์", key: "ใส่ store key" }[route as "install"]} · C5 App` : "C5 App · แอปเสริมจอกลาง Omoda C5";
  if (sub) document.getElementById("s" + sub)?.scrollIntoView();
}

app.addEventListener("click", (e) => {
  const t = (e.target as HTMLElement).closest<HTMLElement>("[data-go],[data-device]");
  if (!t) return;
  if (t.dataset.device) { store.device = t.dataset.device as Device; render(); return; }
  store.step = Number(t.dataset.go);
  if (location.hash.startsWith("#/install")) { render(); document.querySelector(".stop")?.scrollIntoView({ block: "start" }); }
  else location.hash = "#/install";
});
addEventListener("hashchange", () => { render(); if (!location.hash.split("/")[2]) scrollTo(0, 0); });
render();
if (!PUBLIC) document.documentElement.dataset.owner = "1";
