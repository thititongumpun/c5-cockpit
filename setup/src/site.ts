import featuresEn from "@docs/02-features.en.md?raw";
import featuresTh from "@docs/02-features.md?raw";
import storeEn from "@docs/03-store-key.en.md?raw";
import storeTh from "@docs/03-store-key.md?raw";
import changelogEn from "@docs/04-changelog.en.md?raw";
import changelogTh from "@docs/04-changelog.md?raw";
import { L, lang, setLang, type Lang } from "./i18n";
import { installerPanel, PUBLIC } from "./main";
import { sections } from "./md";
import "./style.css";

// docs/media/*.jpg and clips, bundled; docs refer to them as media/<name>
const media = import.meta.glob("@docs/media/*.{jpg,mp4}", { eager: true, query: "?url", import: "default" }) as Record<string, string>;
const img = (src: string) => Object.entries(media).find(([k]) => k.endsWith("/" + src.replace(/^media\//, "")))?.[1] ?? src;

let panel: HTMLElement | undefined;
const featuresMd = L(featuresTh, featuresEn), storeMd = L(storeTh, storeEn), changelogMd = L(changelogTh, changelogEn);
const JAPP = `https://japp.cloud/${lang}`; // JApp publishes the same guides in both languages
const JAPP_GUIDE = `${JAPP}/tutorial/?car=c5shs&device=phone`;
document.documentElement.lang = lang;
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
const ext = (href: string, text: string) => `<a href="${href}" target="_blank" rel="noopener noreferrer">${text}</a>`;

const modelChoice = () => `
  <p><b>${L("รถรุ่นไหน?", "Which model?")}</b></p>
  <div class="seg" role="group" aria-label="${L("รุ่นรถ", "Car model")}">
    <button data-model="ultimate" aria-pressed="${store.model === "ultimate"}">Ultimate 2024–25</button>
    <button data-model="unsure" aria-pressed="${store.model === "unsure"}">${L("Max / ไม่แน่ใจ", "Max / not sure")}</button>
  </div>
  <p>${store.model === "ultimate"
    ? L("ผู้พัฒนาทดสอบกับ Ultimate ปี 2024–25 ที่แสดง Version 1.0", "The developer tested on an Ultimate 2024–25 that shows Version 1.0")
    : L("Max และรถรุ่นอื่นยังไม่ได้ทดสอบ ให้เทียบเมนูและ Version บนจอรถกับคู่มือ JApp ก่อนดำเนินการ", "Max and other models are not tested. Compare the menu and the Version on the car screen with the JApp guide before you go on")}</p>`;

const jappLink = () => `<a class="primary ext" href="${JAPP_GUIDE}" target="_blank" rel="noopener noreferrer">${L("เปิดคู่มือ JApp ในแท็บใหม่", "Open the JApp guide in a new tab")} ${icon.out}</a>
  <p class="fine">${L("กลับมาแท็บนี้เพื่อทำต่อจากขั้นเดิม", "Come back to this tab to go on from the same step")}</p>`;

const STEPS: Step[] = [
  {
    th: "เตรียมอุปกรณ์", en: "Prepare",
    body: (d) => `
      <p>${L("ติดตั้งครั้งแรกต้องเสียบสายเข้ารถครั้งเดียว หลังจากนั้นแอปอัปเดตเอง ทำเองได้ด้วยมือถือ Android เครื่องเดียว ไม่ต้องมีคอม", "The first install needs a cable to the car once. After that the app updates itself. One Android phone is enough, no computer needed")}</p>
      ${modelChoice()}
      <div class="seg" role="group" aria-label="${L("ใช้อะไรติดตั้ง", "Install with")}">
        <button data-device="phone" aria-pressed="${d === "phone"}">${L("มือถือ Android", "Android phone")}</button>
        <button data-device="pc" aria-pressed="${d === "pc"}">${L("คอม Windows / Mac", "Windows / Mac computer")}</button>
      </div>
      <ul class="kit">
        ${d === "phone"
          ? L(`<li><b>มือถือ Android</b> ที่รองรับ OTG และมี Chrome</li><li><b>หัวแปลง OTG</b> Type-C (ตัวผู้) → USB-A (ตัวเมีย)</li>`,
              `<li><b>An Android phone</b> with OTG support and Chrome</li><li><b>An OTG adapter</b>, Type-C (male) → USB-A (female)</li>`)
          : L(`<li><b>คอม Windows 10/11 หรือ Mac</b> ที่มี Chrome หรือ Edge (Firefox, Safari ใช้ไม่ได้)</li><li>คอมมีแต่ช่อง Type-C: ใช้<b>หัวแปลง</b> Type-C → USB-A</li>`,
              `<li><b>A Windows 10/11 computer or a Mac</b> with Chrome or Edge (Firefox and Safari do not work)</li><li>Computer with Type-C ports only: use a Type-C → USB-A <b>adapter</b></li>`)}
        ${L(`<li><b>สาย USB-A ↔ USB-A แบบส่งข้อมูลได้</b> สายชาร์จอย่างเดียวใช้ไม่ได้</li>
        <li><b>อินเทอร์เน็ตให้รถ</b> ฮอตสปอตมือถือหรือ Pocket Wi-Fi ไว้โหลดแอปจากร้านในขั้นสุดท้าย</li>
        <li><b>บัญชี Google</b> ไว้ล็อกอินใน microG หลังติดตั้ง</li>`,
          `<li><b>A USB-A ↔ USB-A data cable.</b> A charge-only cable does not work</li>
        <li><b>Internet for the car:</b> a phone hotspot or a pocket Wi-Fi, to download apps from the store in the last step</li>
        <li><b>A Google account</b> to sign in to microG after the install</li>`)}
      </ul>
      <div class="figs pair">${fig("media/kit-cable.jpg", L("สาย USB-A ↔ USB-A (ตัวผู้ทั้งสองด้าน)", "USB-A ↔ USB-A cable (male on both ends)"))}${d === "phone" ? fig("media/kit-otg.jpg", L("หัวแปลง OTG Type-C → USB-A", "OTG adapter, Type-C → USB-A")) : ""}</div>
      <p class="warn">${L("iPhone ติดตั้งไม่ได้ ใช้มือถือ Android หรือคอมพิวเตอร์", "An iPhone cannot install it. Use an Android phone or a computer")}</p>`,
  },
  {
    th: "ก่อนเสียบสาย", en: "Before you plug in",
    body: () => L(`
      <ol><li>ที่จอรถ <b>ปิด Bluetooth</b></li><li>ยกเลิกการจับคู่มือถือทุกเครื่องในจอรถ</li></ol>
      <p>ช่องที่ใช้คือ <b>USB-A ช่องเดียวกับ CarPlay / Android Auto</b> ช่อง USB-C ในรถชาร์จได้อย่างเดียว</p>`, `
      <ol><li>On the car screen, <b>turn Bluetooth off</b></li><li>Unpair every phone on the car screen</li></ol>
      <p>Use the <b>USB-A port, the one for CarPlay / Android Auto</b>. The USB-C port in the car only charges</p>`),
  },
  {
    th: "เข้าเมนูวิศวกรรม", en: "Engineering menu",
    body: () => `
      ${store.model !== "ultimate" ? `<p>${L("ภาพนี้มาจาก Ultimate ปี 2024–25 ถ้าหน้าจอรถต่างจากภาพ ให้เทียบกับคู่มือ JApp ก่อนทำต่อ", "These pictures are from an Ultimate 2024–25. If your car screen looks different, compare it with the JApp guide before you go on")}</p>${jappLink()}` : ""}
      ${L(`<ol>
        <li>ที่จอรถ เปิด <b>ตั้งค่า → ระบบ</b></li>
        <li>กด<b>รูปเฟืองด้านซ้าย</b>หลาย ๆ ครั้ง จนเข้าหน้า <code>工程模式</code> (ภาษาจีน)</li>
        <li>กดปุ่มขวาล่างสุด <code>加密项</code> จะขึ้นกล่องใส่รหัส</li>
      </ol>`, `<ol>
        <li>On the car screen, open <b>Settings → System</b></li>
        <li>Tap the <b>gear picture on the left</b> many times, until the page <code>工程模式</code> (Chinese) opens</li>
        <li>Tap the bottom-right button <code>加密项</code>. A password box appears</li>
      </ol>`)}
      <p>${ext(`${JAPP}/community/omoda-c5-engineering-menu/`, L("ดูภาพเมนู OMODA C5 ในคู่มือ JApp", "See pictures of the OMODA C5 menu in the JApp guide"))}</p>
      ${fig("media/adb-2.jpg", L("ปุ่ม 加密项 ขวาล่าง", "The 加密项 button, bottom right"))}
      <details><summary>${L("ดูวิดีโอทั้งขั้นตอน", "Watch a video of all the steps")}</summary><video controls preload="none" poster="${img("media/adb-1.jpg")}" src="adb-switch.mp4"></video></details>`,
  },
  {
    th: "ใส่รหัส 6 ตัว", en: "Password",
    body: () => `
      ${modelChoice()}
      ${store.model === "ultimate"
        ? `<p>${L("ถ้ากล่องรหัสบนจอรถเขียน <code>Version 1.0</code> ให้เลือก Version 1.0 ในคู่มือ JApp แล้วทำตามคำแนะนำสำหรับหน้าจอนั้น ถ้า Version ต่างออกไป ให้ใช้ Version ที่จอรถแสดง", "If the password box on the car screen says <code>Version 1.0</code>, choose Version 1.0 in the JApp guide and follow its steps for that screen. If the Version is different, use the Version the car shows")}</p>`
        : `<p>${L("เทียบกล่องรหัสและบรรทัด <code>Version</code> บนจอรถกับคู่มือ JApp ถ้าเมนูหรือ Version ไม่ตรงกับคู่มือ ให้หยุดที่ขั้นนี้", "Compare the password box and the <code>Version</code> line on the car screen with the JApp guide. If the menu or the Version does not match the guide, stop at this step")}</p>`}
      ${fig("media/adb-3.jpg", L("ตัวอย่างกล่องรหัสของ Ultimate 2024–25", "The password box on an Ultimate 2024–25"))}
      ${jappLink()}
      <details><summary>${L("ใช้ Max หรือหน้าจอไม่เหมือนรูป ต้องเลือกอะไร?", "Max, or the screen does not look like the picture: what to choose?")}</summary><p>${L("ดูบรรทัด Version ในกล่องบนจอรถ รุ่น Max ยังไม่ได้ยืนยัน ถ้าหาบรรทัดนี้ไม่เจอ ให้เทียบภาพกับ", "Look at the Version line in the box on the car screen. Max is not confirmed. If you cannot find that line, compare the pictures with the")} ${ext(`${JAPP}/community/omoda-c5-engineering-menu/`, L("คู่มือ OMODA C5", "OMODA C5 guide"))} ${L("ก่อนทำต่อ", "before you go on")}</p></details>
      <details><summary>${L("ถ้าจอรถไม่รับรหัส", "If the car does not accept the password")}</summary><p>${L("ตรวจว่าเลือก Version ตรงกับจอ แล้วดู", "Check that the Version you chose matches the screen, then see")} ${ext(`${JAPP}/community/jaecoo-engineering-menu-password/`, L("คำถามเรื่องรหัสของ JApp", "JApp's questions about the password"))}</p></details>`,
  },
  {
    th: "เปิด ADB Switch", en: "ADB on",
    body: () => `
      ${store.model !== "ultimate" ? `<p>${L("ทำต่อเมื่อจอรถแสดงเมนูตรงกับคู่มือ JApp หากไม่มีเมนูนี้ ให้หยุดที่ขั้นนี้", "Go on only when the car shows the same menu as the JApp guide. If this menu is missing, stop at this step")}</p>` : ""}
      ${L(`<ol>
        <li>กด <code>ADB SWITCH</code></li>
        <li>หาแถว <code>Adb Switch</code></li>
        <li>กด <code>Open</code></li>
      </ol>`, `<ol>
        <li>Tap <code>ADB SWITCH</code></li>
        <li>Find the row <code>Adb Switch</code></li>
        <li>Tap <code>Open</code></li>
      </ol>`)}
      <div class="figs">${fig("media/adb-4.jpg", "ADB SWITCH")}${fig("media/adb-5.jpg", L("แถว Adb Switch", "The Adb Switch row"))}${fig("media/adb-6.jpg", L("เลือก Open", "Choose Open"))}</div>
      <p class="warn">${L("ในหน้านี้ใช้แค่ 加密项 กับ ADB SWITCH อย่ากดปุ่มอื่น", "On this page use only 加密项 and ADB SWITCH. Do not tap any other button")}</p>`,
  },
  {
    th: "เสียบสายและติดตั้ง", en: "Install",
    body: (d) => `
      ${d === "phone"
        ? L(`<p>เสียบ<b>ตามลำดับนี้</b> ไม่งั้นมือถือไม่เห็นรถ</p><ol><li>หัวแปลง OTG เข้ามือถือ (เปล่า ๆ ก่อน)</li><li>สายเข้าช่อง CarPlay / Android Auto ของรถ</li><li>ปลายสายอีกด้านเข้าหัวแปลง</li></ol>`,
            `<p>Plug in <b>in this order</b>, or the phone will not see the car</p><ol><li>The OTG adapter into the phone (with nothing on it yet)</li><li>The cable into the car's CarPlay / Android Auto port</li><li>The other end of the cable into the adapter</li></ol>`)
        : L(`<ol><li>เสียบสายจากคอมเข้าช่อง CarPlay / Android Auto ของรถ</li><li>ถ้าเคยใช้ adb ในคอม ปิดก่อน (<code>adb kill-server</code>)</li></ol>`,
            `<ol><li>Plug the cable from the computer into the car's CarPlay / Android Auto port</li><li>If you use adb on this computer, stop it first (<code>adb kill-server</code>)</li></ol>`)}
      <ol start="${d === "phone" ? 4 : 3}">
        ${L(`<li>กด <b>เชื่อมต่อรถ</b> แล้วเลือกรถในรายการ</li>
        <li>ที่จอรถขึ้น <i>Allow USB debugging?</i> ติ๊ก <b>Always allow</b> แล้วกด <b>Allow</b></li>
        <li>กด <b>ติดตั้ง</b> รอประมาณ 1 นาที หน้านี้จะติดตั้ง ให้สิทธิ์ แล้วตรวจสิทธิ์ให้เอง จนขึ้น <code>✓ ติดตั้งและให้สิทธิ์ C5 App ครบแล้ว</code></li>
        <li>ถ้าขึ้น <code>! ยังขาดสิทธิ์</code> กด <b>ให้สิทธิ์อีกครั้ง</b></li>
        <li>ถ้าต้องการซ่อนแผนที่เดิม กด <b>ตั้งสิทธิ์ซ่อนแผนที่เดิม</b></li>`,
          `<li>Press <b>Connect to the car</b> and choose the car in the list</li>
        <li>The car screen asks <i>Allow USB debugging?</i> Tick <b>Always allow</b>, then tap <b>Allow</b></li>
        <li>Press <b>Install</b> and wait about 1 minute. This page installs the app, grants its permissions and checks them, until it says <code>✓ Installed, C5 App permissions granted</code></li>
        <li>If it says <code>! Permissions still missing</code>, press <b>Grant permissions again</b></li>
        <li>If you want to hide the factory maps, press <b>Allow hiding the factory maps</b></li>`)}
      </ol>
      <p class="warn">${L("ยังไม่ต้องถอดสาย ขั้นถัดไปต้องใช้อีกครั้งหลังลง microG", "Do not unplug the cable yet. The next step needs it once more, after microG is installed")}</p>
      <details><summary>${L("กด “เชื่อมต่อรถ” แล้วรายการว่าง?", "Pressed “Connect to the car” and the list is empty?")}</summary>
        <ol>
          <li>${L("เช็กสายก่อน: ใช้สาย USB-A ที่ส่งข้อมูลได้ เสียบช่องเดียวกับ CarPlay / Android Auto ของรถ ถ้าสายชาร์จได้แต่ไม่มีอุปกรณ์ขึ้น ให้ลองสายข้อมูลเส้นอื่น", "Check the cable first: use a USB-A cable that carries data, in the car's CarPlay / Android Auto port. If it charges but no device shows, try another data cable")}</li>
          <li>${d === "phone"
            ? L("ถอดสาย แล้วเสียบหัว OTG เข้ามือถือก่อน ต่อสายเข้ารถ จากนั้นค่อยต่อปลายสายเข้าหัว OTG", "Unplug, then put the OTG adapter into the phone first, the cable into the car, and last the cable into the adapter")
            : L("ปิดโปรแกรมหรือแท็บอื่นที่กำลังเชื่อมต่อรถผ่าน USB แล้วลองเชื่อมต่อจากหน้านี้อีกครั้ง", "Close any other program or tab that is connected to the car over USB, then connect from this page again")}</li>
          <li>${L("เปิดจอรถไว้ ตรวจว่า Bluetooth ปิดและ ADB Switch อยู่ที่ Open แล้วกด <b>เชื่อมต่อรถ</b> อีกครั้ง เมื่อเลือกรถได้ ให้กด <b>Allow</b> บนจอรถ", "Keep the car screen on, check that Bluetooth is off and ADB Switch is at Open, then press <b>Connect to the car</b> again. When you can choose the car, tap <b>Allow</b> on the car screen")}</li>
        </ol>
        ${ext(`${JAPP}/community/webusb-car-not-found/`, L("ดูวิธีแก้เมื่อ WebUSB ไม่พบรถในคู่มือ JApp", "JApp guide: what to do when WebUSB does not find the car"))}
      </details>`,
    extra: () => (panel ??= installerPanel()), // one panel: keeps the USB connection across re-renders
  },
  {
    th: "เปิดครั้งแรก", en: "First run",
    body: () => `
      ${L(`<ol>
        <li>เปิดแอป <b>C5 App</b> ในรถ</li>
        <li>แท็บ <b>ระบบ</b>: ถ้ามีปุ่ม <code>Notification access</code> หรือ <code>Overlay permission</code> กดแล้วเปิดสิทธิ์ให้ C5 App จนขึ้น <code>✓ สิทธิ์ครบ</code></li>
        <li><b>ต่อ Wi-Fi ก่อนเปิดร้าน</b> เปิดฮอตสปอตมือถือหรือ Pocket Wi-Fi แล้วไปที่ C5 App → ระบบ → <b>เลือก Wi-Fi</b> แตะชื่อเครือข่าย ใส่รหัสแล้วกด <b>บันทึก</b> รอให้จอรถแสดงชื่อเครือข่ายที่เชื่อมต่อ</li>
        <li>ระบบ → <b>เปิดร้าน</b>: ติดตั้ง <b>microG</b> ก่อน เปิดแล้วล็อกอินบัญชี Google จากนั้นติดตั้ง Google Maps และ YouTube</li>
        <li><b>ให้สิทธิ์ microG</b> สายยังเสียบอยู่: กด <b>ก่อนหน้า</b> กลับไปสถานีที่ 6 แล้วกด <b>ให้สิทธิ์อีกครั้ง</b> จนขึ้น <code>✓ ติดตั้งและให้สิทธิ์ครบแล้ว รวม microG</code> ถ้าข้ามข้อนี้ Google Maps อาจหาตำแหน่งรถไม่เจอ</li>
        <li>ตั้งภาษา Google Maps เป็น<b>ภาษาไทย</b> (การ์ดเลี้ยวอ่านระยะทางภาษาไทยเท่านั้น)</li>
        <li><b>ซ่อนแผนที่เดิมของรถ (ไม่บังคับ)</b> หลังตั้งสิทธิ์ในหน้าเว็บติดตั้ง ให้เปิด C5 App → ระบบ → <b>ซ่อนแผนที่เดิมของรถ</b> ปิดสวิตช์เดิมเพื่อแสดงแผนที่อีกครั้ง</li>
        <li><b>ถอดสาย</b> แล้วเปิด Bluetooth และจับคู่มือถือกลับได้ตามปกติ</li>
      </ol>
      <p><b>เสร็จเมื่อ:</b> หน้านี้ขึ้น ✓ ครบรวม microG · C5 App แท็บระบบขึ้น ✓ สิทธิ์ครบ · Google Maps เห็นตำแหน่งรถ</p>
      <p>ถ้ารีสตาร์ทจอรถแล้วเชื่อมต่อไม่ได้ เปิด ADB Switch → Open ใหม่ (ขั้นที่ 5)</p>`, `<ol>
        <li>Open <b>C5 App</b> on the car</li>
        <li>Tab <b>ระบบ</b> (System): if there is a button <code>Notification access</code> or <code>Overlay permission</code>, tap it and allow C5 App, until it shows <code>✓ สิทธิ์ครบ</code> (all permissions granted)</li>
        <li><b>Join Wi-Fi before you open the store.</b> Turn on a phone hotspot or a pocket Wi-Fi, then in C5 App → ระบบ → <b>เลือก Wi-Fi</b> (Choose Wi-Fi) tap the network name, type the password and tap <b>บันทึก</b> (Save). Wait until the car screen shows the name of the network</li>
        <li>ระบบ → <b>เปิดร้าน</b> (Open the store): install <b>microG</b> first, open it and sign in with your Google account. Then install Google Maps and YouTube</li>
        <li><b>Grant microG its permissions.</b> The cable is still in: press <b>Back</b> to return to station 6 and press <b>Grant permissions again</b>, until it says <code>✓ Installed, all permissions granted, microG included</code>. If you skip this, Google Maps may not find the car's position</li>
        <li>Set the Google Maps language to <b>Thai</b>. This is required: the turn card on the driver's screen reads only Thai distance text, so it stays empty when Maps is in English</li>
        <li><b>Hide the car's factory maps (optional).</b> After you allowed it on this page, open C5 App → ระบบ → <b>ซ่อนแผนที่เดิมของรถ</b> (Hide the factory maps). Turn the same switch off to show them again</li>
        <li><b>Unplug the cable.</b> You can turn Bluetooth on and pair your phone again</li>
      </ol>
      <p><b>You are done when:</b> this page shows ✓ with microG included · the ระบบ tab in C5 App shows ✓ สิทธิ์ครบ · Google Maps shows the car's position</p>
      <p>If the car screen restarts and this page cannot connect, set ADB Switch → Open again (step 5)</p>`)}
      <div class="onward"><a href="#/features">${L("ดูฟีเจอร์และวิธีใช้", "Features and how to use them")} ${icon.arrow}</a><a href="#/store">${L("เปิดร้าน C5", "C5 Store")} ${icon.arrow}</a></div>`,
  },
];

const header = (route: string) => `
  <header class="bar">
    <a class="brand" href="#/">C5 App</a>
    <nav aria-label="${L("เมนู", "Menu")}">
      <a href="#/install" ${route === "install" ? 'aria-current="page"' : ""}>${L("ติดตั้ง", "Install")}</a>
      <a href="#/features" ${route === "features" ? 'aria-current="page"' : ""}>${L("ฟีเจอร์", "Features")}</a>
      <a href="#/store" ${route === "store" ? 'aria-current="page"' : ""}>${L("เปิดร้าน C5", "C5 Store")}</a>
      <a href="#/" data-lang="${L("en", "th")}" lang="${L("en", "th")}">${L("English", "ไทย")}</a>
    </nav>
  </header>`;

const footer = () => `
  <footer>
    <p>${L("ทดสอบบน Omoda C5 ที่ขายในไทย รุ่นหรือซอฟต์แวร์อื่นไม่รับประกันว่าใช้ได้ ใช้ด้วยความเสี่ยงของคุณเอง", "Tested on the Omoda C5 sold in Thailand. Other models or software versions may not work. Use at your own risk")}</p>
    <p>${L("วิธีเปิด ADB และตัวคำนวณรหัส: ขอบคุณ", "How to open ADB, and the password calculator: thanks to")} <a href="${JAPP}/tutorial/" target="_blank" rel="noopener">JApp</a>
      ${repo ? ` · <a href="${repo}" target="_blank" rel="noopener">${L("โค้ด", "Source code")} (GPL-3.0)</a> · <a href="${repo}/releases" target="_blank" rel="noopener">${L("ทุกเวอร์ชัน", "All versions")}</a> · <a href="${repo}/issues" target="_blank" rel="noopener">${L("ติดต่อผู้พัฒนา / แจ้งปัญหา", "Contact the developer / report a problem")}</a>` : ""}</p>
  </footer>`;

/** A station on the line: passed / current / ahead. */
const station = (i: number, s: { th: string; en: string }, state: "done" | "cur" | "next", tag: "button" | "div" = "button") =>
  `<${tag} class="stn ${state}" ${tag === "button" ? `data-go="${i}"` : ""} ${state === "cur" ? 'aria-current="step"' : ""}>
    <span class="dot">${state === "done" ? icon.check : ""}</span>
    <span class="nm"><b>${L(s.th, s.en)}</b>${lang === "th" ? `<small>${s.en}</small>` : ""}</span>
  </${tag}>`;

/** The driver's screen, edge to edge under the green line: what the app is for, before any words. */
const stage = () => `
  <figure class="stage">
    <img src="${img("media/show-cluster-google.jpg")}" width="1600" height="729" fetchpriority="high"
      alt="${L("หน้าปัด Omoda C5 แสดงแผนที่ Google เต็มจอ มีการ์ดเลี้ยว เส้นทาง และเวลาถึง", "The Omoda C5 driver's screen showing Google's map full width, with the turn card, the route and the arrival time")}">
    <figcaption>${L("แผนที่ Google เต็มหน้าปัด: เส้นทาง เลี้ยวถัดไป และเวลาถึง", "Google's map across the driver's screen: the route, the next turn and the arrival time")}</figcaption>
  </figure>`;

const shot = (src: string, h: number, lead: string, text: string, cls = "") =>
  `<figure${cls ? ` class="${cls}"` : ""}><img src="${img(src)}" width="${cls ? 1600 : 1200}" height="${h}" alt="${lead}: ${text}" loading="lazy"><figcaption><b>${lead}</b> ${text}</figcaption></figure>`;

function home() {
  const feats = sections(featuresMd, img).sections.map((s) => s.title);
  return `
    <section class="hero">
      <h1>${L("Google Maps บนจอคนขับ Omoda C5", "Google Maps on the Omoda C5 driver's screen")}</h1>
      <p class="lead">${L("C5 App เป็นแอปเสริมจอกลาง: ส่งแผนที่และการ์ดเลี้ยวขึ้นหน้าปัด ปิด DMS เอง สั่งแอร์ด้วยท่าปัด และอีกหลายอย่าง", "C5 App is an add-on app for the centre screen: it puts the map and the turn card on the driver's screen, turns DMS off for you, sets the air conditioning with a swipe, and more")}</p>
      <a class="primary" href="#/install">${L("เริ่มติดตั้ง", "Start the install")} ${icon.arrow}</a>
      <a class="ghost" href="#/store">${L("เปิดร้าน C5", "C5 Store")} ${icon.arrow}</a>
      <p class="fine">${L("ทำเองได้: มือถือ Android หรือคอม กับสาย USB หนึ่งเส้น ติดตั้งครั้งเดียว อัปเดตเอง", "Do it yourself: an Android phone or a computer, and one USB cable. Install once, it updates itself")}</p>
      <p class="count" id="dl" hidden></p>
    </section>
    <section class="show">
      <h2>${L("เห็นอะไรบนจอรถ", "What you see in the car")}</h2>
      <div class="shots">
        ${shot("media/show-centre-maps.jpg", 579, L("จอกลาง", "Centre screen"), L("Google Maps รุ่นสำหรับจอรถ เลือกไอคอนรถและตึก 3 มิติได้ ความเร็วกับแบตอยู่มุมซ้ายล่าง", "Google Maps made for car screens. You can choose a car icon and 3D buildings. Speed and battery sit bottom left"), "wide")}
        ${shot("media/show-cluster-box.jpg", 778, L("กรอบแผนที่", "Map box"), L("แผนที่อยู่กลางหน้าปัด พร้อมเลี้ยวถัดไปและเพลงที่เล่นอยู่", "The map in the middle of the driver's screen, with the next turn and the song that is playing"))}
        ${shot("media/show-turn-lane.jpg", 900, L("การ์ดเลี้ยว", "Turn card"), L("ระยะ ทิศที่ต้องเลี้ยว และเลนที่ต้องใช้ อยู่ตรงหน้าคนขับ", "The distance, the direction and the lane to use, in front of the driver"))}
      </div>
      <p class="fine">${L("ภาพถ่ายจากรถของผู้พัฒนา", "Photos from the developer's car")} · <a href="#/features">${L("ดูทุกฟีเจอร์และวิธีเปิด", "All features and how to turn them on")}</a></p>
    </section>
    <section class="now" id="now" hidden>
      <div class="card" id="ver"></div>
      <div class="card" id="apps"></div>
    </section>
    <section class="route">
      <h2>${L("เส้นทางติดตั้ง", "The install route")}</h2>
      <div class="line">${STEPS.map((s, i) => station(i, s, i < store.step ? "done" : i === store.step ? "cur" : "next")).join("")}</div>
    </section>
    <section class="route">
      <h2>${L("ทำอะไรได้บ้าง", "What it does")}</h2>
      <div class="line">${feats.map((t, i) => `<a class="stn next" href="#/features/${i}"><span class="dot"></span><span class="nm"><b>${t}</b></span></a>`).join("")}</div>
    </section>`;
}

const esc = (t: string) => t.replace(/[&<>"]/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;" })[c]!);
// Gregorian year: the changelog and the rest of the site write 2026, not the Thai default 2569.
const thDate = (iso: string) => new Date(iso).toLocaleDateString(L("th-TH-u-ca-gregory", "en-GB"), { day: "numeric", month: "short", year: "numeric" });

/** Home: latest C5 App version (api/version.json, written by the release) and the store list (store proxy /store-list). */
async function fillNow() {
  const get = (u: string) => fetch(u, { cache: "no-cache" }).then((r) => (r.ok ? r : null)).catch(() => null);
  const [vr, sr] = await Promise.all([get("api/version.json"), __STORE_BASE__ ? get(`${__STORE_BASE__}/store-list`) : null]);
  const [v, apps] = await Promise.all([vr, sr].map((r) => r?.json().catch(() => null)));
  const ver = document.getElementById("ver"), list = document.getElementById("apps"), dl = document.getElementById("dl");
  if (!ver || !list || !dl) return; // left the home page meanwhile
  // Cars that opened the C5 Store, counted by our server; it sends the number only from 5 cars up.
  const cars = Number(sr?.headers.get("x-c5-cars"));
  if (cars >= 5) { dl.innerHTML = L(`รถที่ใช้ร้าน C5 แล้ว <b>${cars}</b> คัน`, `<b>${cars}</b> cars use the C5 Store`); dl.hidden = false; }
  if (v?.versionName) ver.innerHTML = `<h2>${L("C5 App รุ่นล่าสุด", "Latest C5 App")}</h2><p class="big">${esc(String(v.versionName))}</p>
    <p><a href="#/changelog">${L("มีอะไรใหม่", "What is new")}</a> · <a href="api/apk" download="c5-app-${esc(String(v.versionName))}.apk">${L("ดาวน์โหลด APK", "Download the APK")}</a>${repo ? ` · <a href="${repo}/releases" target="_blank" rel="noopener">${L("ทุกเวอร์ชัน", "All versions")}</a>` : ""}</p>`;
  if (Array.isArray(apps) && apps.length) list.innerHTML = `<h2>${L("แอปในร้าน C5", "Apps in the C5 Store")}</h2><ul class="apps">${
    apps.map((a: { name: string; versionName: string; bytes: number; updated: string | null }) =>
      `<li><b>${esc(a.name)}</b><span>${esc(a.versionName)}</span><small>${[a.bytes ? Math.round(a.bytes / 1048576) + " MB" : "", a.updated ? L("อัปเดต ", "updated ") + thDate(a.updated) : ""].filter(Boolean).join(" · ")}</small></li>`).join("")
  }</ul><p class="fine">${L("ลงจากในรถ: C5 App → ระบบ → เปิดร้าน", "Install them on the car: C5 App → ระบบ (System) → เปิดร้าน (Open the store)")}</p>`;
  ver.hidden = !ver.innerHTML; list.hidden = !list.innerHTML;
  document.getElementById("now")!.hidden = !ver.innerHTML && !list.innerHTML;
}

function install() {
  const cur = store.step, d = store.device;
  return `
    <section class="page">
      <h1>${L("ติดตั้ง C5 App", "Install C5 App")}</h1>
      <p class="lead">${L(`สำหรับ Omoda C5 ที่ขายในไทย · ${STEPS.length} สถานี อยู่ที่สถานี ${cur + 1}`, `For the Omoda C5 sold in Thailand · ${STEPS.length} stations, you are at station ${cur + 1}`)}</p>
      <div class="line ride">
        ${STEPS.map((s, i) => i === cur
          ? `<div class="stop">${station(i, s, "cur", "div")}<div class="platform" id="platform">${s.body(d)}<div id="extra"></div>
              <div class="move">${i > 0 ? `<button class="ghost" data-go="${i - 1}">${icon.back} ${L("ก่อนหน้า", "Back")}</button>` : "<span></span>"}
              ${i < STEPS.length - 1 ? `<button class="primary" data-go="${i + 1}">${L("ถัดไป", "Next")}: ${L(STEPS[i + 1].th, STEPS[i + 1].en)} ${icon.arrow}</button>` : ""}</div></div></div>`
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
      ${cls === "features" ? `<nav class="index" aria-label="${L("ฟีเจอร์ทั้งหมด", "All features")}">${d.sections.map((s, i) => `<a href="#/features/${i}">${s.title}</a>`).join("")}</nav>` : ""}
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
  const page = route === "install" ? install() : route === "features" ? doc(featuresMd, "features") : route === "store" ? doc(storeMd, "store") : route === "changelog" ? doc(changelogMd, "changelog") : null;
  app.replaceChildren(h(header(route) + (page ? "" : stage()) + `<div class="wrap">${page ?? home()}</div>` + footer()));
  if (route === "install") {
    const extra = STEPS[store.step].extra;
    if (extra) document.getElementById("extra")!.append(extra());
  }
  if (document.getElementById("now")) void fillNow();
  const name = ({ install: L("ติดตั้ง", "Install"), features: L("ฟีเจอร์", "Features"), store: L("เปิดร้าน C5", "C5 Store"), changelog: L("มีอะไรใหม่", "What is new") } as Record<string, string>)[route];
  document.title = name ? `${name} · C5 App` : L("C5 App · แอปเสริมจอกลาง Omoda C5", "C5 App · add-on app for the Omoda C5 centre screen");
  land(sub);
}

let landing: AbortController | undefined;
/** Scrolls to station `sub` of a doc page and keeps it there while the photos above it load. */
function land(sub: string | undefined) {
  landing?.abort();
  const at = sub ? document.getElementById("s" + sub) : null;
  if (!at) return;
  at.style.scrollMarginTop = `${(document.querySelector<HTMLElement>(".bar")?.offsetHeight ?? 60) + 12}px`; // the sticky bar is two rows on a phone
  at.scrollIntoView();
  // lazy photos above the station have no reserved height: load them now and land again as each one arrives,
  // until the reader moves the page
  const { signal } = (landing = new AbortController());
  for (const ev of ["wheel", "touchmove", "keydown"]) addEventListener(ev, () => landing?.abort(), { signal, passive: true });
  for (const i of app.querySelectorAll("img")) {
    if (!(i.compareDocumentPosition(at) & Node.DOCUMENT_POSITION_FOLLOWING)) break;
    i.loading = "eager";
    i.addEventListener("load", () => at.scrollIntoView(), { once: true, signal });
  }
}

app.addEventListener("click", (e) => {
  // the same station again: the hash does not change, so no hashchange comes
  const same = (e.target as HTMLElement).closest<HTMLAnchorElement>(".index a");
  if (same && same.hash === location.hash) { land(location.hash.split("/")[2]); return; }
  const t = (e.target as HTMLElement).closest<HTMLElement>("[data-go],[data-device],[data-model],[data-lang]");
  if (!t) return;
  if (t.dataset.lang) { e.preventDefault(); setLang(t.dataset.lang as Lang); return; }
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
