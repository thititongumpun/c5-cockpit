import { Adb, AdbDaemonTransport } from "@yume-chan/adb";
import AdbWebCredentialStore from "@yume-chan/adb-credential-web";
import { AdbDaemonWebUsbDeviceManager } from "@yume-chan/adb-daemon-webusb";
import { ReadableStream } from "@yume-chan/stream-extra";
import { APK_PATH, CLEANUP_CMD, DEX_PATH, DUMPSYS_CMD, INSTALL_CMD, MICROG_PATH_CMD, OWNER_SET_CMD, OWNER_STATE_CMD, grantsFor, parseOwner, installSucceeded, isAllowed, isPushAllowed, parseDumpsys, sha256Hex, type Installed } from "./commands";

export const PUBLIC = import.meta.env.VITE_PUBLIC === "1";
let adb: Adb | undefined;
let installed: Installed | null = null;
let target: { versionCode: number; versionName: string; sha256: string } | undefined;

const el = <K extends keyof HTMLElementTagNameMap>(tag: K, text = "", cls = ""): HTMLElementTagNameMap[K] => {
  const e = document.createElement(tag);
  e.textContent = text;
  e.className = cls;
  return e;
};
const log = el("pre", "", "log");
const say = (s: string) => { log.textContent += s + "\n"; log.scrollTop = log.scrollHeight; };
const phase = el("h3", "พร้อมเชื่อมต่อรถ");
phase.setAttribute("role", "status");
function report(message: string) {
  phase.textContent = message;
  say(message);
}
const sleep = (ms: number) => new Promise((r) => setTimeout(r, ms));

// The ONE place a shell command runs: anything outside the allow-list throws.
async function shell(cmd: string): Promise<string> {
  if (!isAllowed(cmd, PUBLIC)) throw new Error("command not allowed: " + cmd);
  return (await adb!.subprocess.noneProtocol.spawnWaitText(cmd)).trim();
}

// The ONE place a file is pushed: only the two /data/local/tmp paths.
async function push(path: string, data: Uint8Array) {
  if (!isPushAllowed(path)) throw new Error("push not allowed: " + path);
  const sync = await adb!.sync();
  try {
    const file = new ReadableStream<Uint8Array>({
      start(c) {
        for (let i = 0; i < data.length; i += 65536) c.enqueue(data.subarray(i, i + 65536));
        c.close();
      },
    });
    await sync.write({ filename: path, file, permission: 0o644 });
  } finally {
    await sync.dispose();
  }
}

async function readInstalled(): Promise<Installed | null> {
  return parseDumpsys(await shell(DUMPSYS_CMD));
}

function button(label: string, fn: () => Promise<void>): HTMLButtonElement {
  const b = el("button", label);
  b.onclick = async () => {
    b.dataset.busy = "1";
    try { await fn(); } catch (e) { report("! " + (e instanceof Error ? e.message : String(e))); }
    delete b.dataset.busy;
  };
  return b;
}

const installBtn = button("ติดตั้ง", doInstall);
const grantBtn = button("ให้สิทธิ์อีกครั้ง", doGrants);
const ownerBtn = PUBLIC ? null : button("ตั้ง C5 App เป็น Device Owner", doOwner);
const status = el("p", "", "status");

function installLabel() {
  if (!installed) return "ติดตั้ง";
  if (!target || installed.versionCode < target.versionCode) return "อัปเดต";
  return "ลงทับรุ่นเดิม";
}

async function connect() {
  const mgr = AdbDaemonWebUsbDeviceManager.BROWSER;
  if (!mgr) return report("เบราว์เซอร์นี้ต่อสาย USB ไม่ได้: ใช้ Chrome หรือ Edge บนคอม หรือ Chrome บนมือถือ Android");
  const dev = await mgr.requestDevice();
  if (!dev) return report("ไม่ได้เลือกรถ: ถ้าไม่มีชื่อให้เลือก เช็กว่าเปิด ADB Switch แล้ว และสายเป็นสายส่งข้อมูล");
  report("รอกด Allow บนจอรถ");
  const transport = await AdbDaemonTransport.authenticate({
    serial: dev.serial,
    connection: await dev.connect(),
    credentialStore: new AdbWebCredentialStore("C5 App setup"),
  });
  adb = new Adb(transport);
  const model = await shell("getprop ro.product.model");
  installed = await readInstalled();
  target = await (await fetch("api/version.json")).json();
  status.textContent = `${model} · ${installed ? "C5 App " + installed.versionName : "ยังไม่มี C5 App"} · ล่าสุด ${target!.versionName}`;
  report("เชื่อมต่อแล้ว · พร้อมติดตั้ง");
  installBtn.textContent = installLabel();
  installBtn.hidden = grantBtn.hidden = false;
  if (ownerBtn) ownerBtn.hidden = false;
}

async function doInstall() {
  if (!target) throw new Error("ยังไม่ได้เชื่อมต่อ");
  const before = await readInstalled();
  try {
    report("ขั้น 1/4 · กำลังดาวน์โหลดไฟล์ติดตั้ง");
    const apk = new Uint8Array(await (await fetch("api/apk")).arrayBuffer());
    if ((await sha256Hex(apk)) !== target.sha256) throw new Error("sha256 ไม่ตรง ไม่ติดตั้ง");
    const dex = new Uint8Array(await (await fetch("ojs.dex")).arrayBuffer());
    report(`ขั้น 2/4 · ส่งไฟล์ไปรถ (${(apk.length / 1048576).toFixed(0)} MB)…`);
    await push(DEX_PATH, dex);
    await push(APK_PATH, apk);
    report("ขั้น 3/4 · กำลังติดตั้ง… รอประมาณ 1 นาที");
    const out = await shell(INSTALL_CMD);
    say(out);
    report("ขั้น 4/4 · ตรวจสอบเวอร์ชันบนรถ");
    for (let i = 0; i < 60; i++) {
      const now = await readInstalled();
      if (installSucceeded(before, now, target.versionCode)) {
        installed = now;
        report(`✓ ติดตั้งแล้ว ${now!.versionName}`);
        installBtn.textContent = installLabel();
        return;
      }
      await sleep(2000);
    }
    report("! ติดตั้งไม่สำเร็จ (versionCode / lastUpdateTime ไม่เปลี่ยนใน 120 วินาที)");
  } finally {
    await shell(CLEANUP_CMD).catch((e) => say("! ลบไฟล์ชั่วคราวไม่ได้: " + e));
  }
}

async function doGrants() {
  const hasMicrog = (await shell(MICROG_PATH_CMD).catch(() => "")).includes("package:");
  for (const g of grantsFor(hasMicrog)) {
    try {
      const out = await shell(g);
      say(`✓ ${g.slice(0, 60)}${out ? "\n   " + out : ""}`);
    } catch (e) {
      say(`! ${g.slice(0, 60)}\n   ${e}`);
    }
  }
}

async function doOwner() {
  if (!installed) throw new Error("ติดตั้ง C5 App ก่อน");
  const cur = parseOwner(await shell(OWNER_STATE_CMD));
  if (cur === "app.ojapp") return say("✓ C5 App เป็น Device Owner อยู่แล้ว");
  if (cur) return say(`! ${cur} เป็น Device Owner อยู่ · ต้องปลดก่อน (JaecooApp → System → Clear Device Owner)`);
  const out = await shell(OWNER_SET_CMD);
  say(out);
  const now = parseOwner(await shell(OWNER_STATE_CMD));
  say(now === "app.ojapp" ? "✓ C5 App เป็น Device Owner แล้ว" : "! ตั้งไม่สำเร็จ · ถ้าข้อความข้างบนพูดถึง accounts: ต้องเอาบัญชี Google ใน microG ออกก่อน แล้วล็อกอินใหม่ทีหลัง");
}

/** The installer: connect, install, grants (and Device Owner on the owner build), with its log. */
export function installerPanel(): HTMLElement {
  const box = el("div", "", "installer");
  const connectBtn = button("เชื่อมต่อรถ", connect);
  connectBtn.className = "primary";
  installBtn.hidden = grantBtn.hidden = true;
  if (ownerBtn) ownerBtn.hidden = true;
  const details = el("details");
  const copy = el("button", "คัดลอกบันทึก");
  copy.onclick = async () => {
    try {
      await navigator.clipboard.writeText(log.textContent ?? "");
      copy.textContent = "คัดลอกแล้ว";
    } catch {
      copy.textContent = "เลือกข้อความในบันทึกแล้วคัดลอก";
    }
  };
  details.append(el("summary", "ดูรายละเอียดการติดตั้ง"), copy, log);
  box.append(phase, connectBtn, status, installBtn, grantBtn, ...(ownerBtn ? [ownerBtn] : []), details);
  if (!navigator.usb) report("เบราว์เซอร์นี้ต่อสาย USB ไม่ได้: ใช้ Chrome หรือ Edge บนคอม หรือ Chrome บนมือถือ Android");
  return box;
}
