import { Adb, AdbDaemonTransport } from "@yume-chan/adb";
import AdbWebCredentialStore from "@yume-chan/adb-credential-web";
import { AdbDaemonWebUsbDeviceManager } from "@yume-chan/adb-daemon-webusb";
import { ReadableStream } from "@yume-chan/stream-extra";
import { L } from "./i18n";
import { ACCOUNTS_CMD, accountTypes, ownerBlockedByAccount, APK_PATH, CHECKS, CLEANUP_CMD, DEX_PATH, DUMPSYS_CMD, INSTALL_CMD, MICROG_PATH_CMD, OWNER_SET_CMD, OWNER_STATE_CMD, grantsFor, parseOwner, installSucceeded, isAllowed, isPushAllowed, parseDumpsys, sha256Hex, type Installed } from "./commands";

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
const phase = el("h3", L("พร้อมเชื่อมต่อรถ", "Ready to connect to the car"));
phase.setAttribute("role", "status");
function report(message: string) {
  phase.textContent = message;
  say(message);
}
const sleep = (ms: number) => new Promise((r) => setTimeout(r, ms));

// The ONE place a shell command runs: anything outside the allow-list throws.
async function shell(cmd: string): Promise<string> {
  if (!isAllowed(cmd)) throw new Error("command not allowed: " + cmd);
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

const installBtn = button(L("ติดตั้ง", "Install"), doInstall);
const grantBtn = button(L("ให้สิทธิ์อีกครั้ง", "Grant permissions again"), doGrants);
const ownerBtn = button(L("ตั้งสิทธิ์ซ่อนแผนที่เดิม", "Allow hiding the factory maps"), doOwner);
const status = el("p", "", "status");

function installLabel() {
  if (!installed) return L("ติดตั้ง", "Install");
  if (!target || installed.versionCode < target.versionCode) return L("อัปเดต", "Update");
  return L("ลงทับรุ่นเดิม", "Reinstall this version");
}

const NO_USB = L("เบราว์เซอร์นี้ต่อสาย USB ไม่ได้: ใช้ Chrome หรือ Edge บนคอม หรือ Chrome บนมือถือ Android", "This browser cannot use a USB cable: use Chrome or Edge on a computer, or Chrome on an Android phone");

async function connect() {
  const mgr = AdbDaemonWebUsbDeviceManager.BROWSER;
  if (!mgr) return report(NO_USB);
  const dev = await mgr.requestDevice();
  if (!dev) return report(L("ไม่ได้เลือกรถ: ถ้าไม่มีชื่อให้เลือก เช็กว่าเปิด ADB Switch แล้ว และสายเป็นสายส่งข้อมูล", "No car chosen: if the list is empty, check that ADB Switch is open and the cable carries data"));
  report(L("รอกด Allow บนจอรถ", "Waiting for Allow on the car screen"));
  const transport = await AdbDaemonTransport.authenticate({
    serial: dev.serial,
    connection: await dev.connect(),
    credentialStore: new AdbWebCredentialStore("C5 App setup"),
  });
  adb = new Adb(transport);
  const model = await shell("getprop ro.product.model");
  installed = await readInstalled();
  target = await (await fetch("api/version.json")).json();
  status.textContent = `${model} · ${installed ? "C5 App " + installed.versionName : L("ยังไม่มี C5 App", "C5 App not installed")} · ${L("ล่าสุด", "latest")} ${target!.versionName}`;
  report(L("เชื่อมต่อแล้ว · พร้อมติดตั้ง", "Connected · ready to install"));
  installBtn.textContent = installLabel();
  installBtn.hidden = grantBtn.hidden = false;
  ownerBtn.hidden = !installed;
}

async function doInstall() {
  if (!target) throw new Error(L("ยังไม่ได้เชื่อมต่อ", "Not connected yet"));
  const before = await readInstalled();
  try {
    report(L("ขั้น 1/5 · กำลังดาวน์โหลดไฟล์ติดตั้ง", "Step 1/5 · downloading the install file"));
    const apk = new Uint8Array(await (await fetch("api/apk")).arrayBuffer());
    if ((await sha256Hex(apk)) !== target.sha256) throw new Error(L("sha256 ไม่ตรง ไม่ติดตั้ง", "sha256 does not match, not installing"));
    const dex = new Uint8Array(await (await fetch("ojs.dex")).arrayBuffer());
    report(`${L("ขั้น 2/5 · ส่งไฟล์ไปรถ", "Step 2/5 · sending the file to the car")} (${(apk.length / 1048576).toFixed(0)} MB)…`);
    await push(DEX_PATH, dex);
    await push(APK_PATH, apk);
    report(L("ขั้น 3/5 · กำลังติดตั้ง… รอประมาณ 1 นาที", "Step 3/5 · installing… about 1 minute"));
    const out = await shell(INSTALL_CMD);
    say(out);
    report(L("ขั้น 4/5 · ตรวจสอบเวอร์ชันบนรถ", "Step 4/5 · checking the version on the car"));
    for (let i = 0; i < 60; i++) {
      const now = await readInstalled();
      if (installSucceeded(before, now, target.versionCode)) {
        installed = now;
        say(`✓ ${L("ติดตั้งแล้ว", "Installed")} ${now!.versionName}`);
        installBtn.textContent = installLabel();
        ownerBtn.hidden = false;
        report(L("ขั้น 5/5 · ให้สิทธิ์และตรวจสิทธิ์", "Step 5/5 · granting and checking permissions"));
        await doGrants(); // the guide promises grants right after install
        return;
      }
      await sleep(2000);
    }
    report(L("! ติดตั้งไม่สำเร็จ (versionCode / lastUpdateTime ไม่เปลี่ยนใน 120 วินาที)", "! Install failed (versionCode / lastUpdateTime did not change in 120 seconds)"));
  } finally {
    await shell(CLEANUP_CMD).catch((e) => say(L("! ลบไฟล์ชั่วคราวไม่ได้: ", "! Could not delete the temporary files: ") + e));
  }
}

async function doGrants() {
  const hasMicrog = (await shell(MICROG_PATH_CMD).catch(() => "")).includes("package:");
  for (const g of grantsFor(hasMicrog)) {
    try {
      const out = await shell(g);
      say(`→ ${g.slice(0, 60)}${out ? "\n   " + out : ""}`);
    } catch (e) {
      say(`! ${g.slice(0, 60)}\n   ${e}`);
    }
  }
  // a command that ran is not a permission that holds: read each one back
  const missing: string[] = [];
  for (const c of CHECKS.filter((c) => hasMicrog || !c.microg)) {
    const ok = c.ok(await shell(c.cmd).catch(() => ""));
    say(`${ok ? "✓" : "!"} ${L(c.th, c.en)}`);
    if (!ok) missing.push(L(c.th, c.en));
  }
  if (!hasMicrog) say(L("· ยังไม่มี microG: ลงจากร้าน C5 แล้วกลับมากด ให้สิทธิ์อีกครั้ง (เสียบสายไว้)", "· microG is not installed yet: install it from the C5 Store, then press Grant permissions again (keep the cable in)"));
  report(missing.length
    ? `! ${L("ยังขาดสิทธิ์", "Permissions still missing")}: ${missing.join(" · ")} · ${L("กด ให้สิทธิ์อีกครั้ง", "press Grant permissions again")}`
    : hasMicrog
      ? L("✓ ติดตั้งและให้สิทธิ์ครบแล้ว รวม microG", "✓ Installed, all permissions granted, microG included")
      : L("✓ ติดตั้งและให้สิทธิ์ C5 App ครบแล้ว · เหลือ microG (ทำในขั้นถัดไป เสียบสายไว้ก่อน)", "✓ Installed, C5 App permissions granted · microG is left (next step, keep the cable in)"));
}

async function doOwner() {
  if (!installed) throw new Error(L("ติดตั้ง C5 App ก่อน", "Install C5 App first"));
  const current = parseOwner(await shell(OWNER_STATE_CMD));
  if (current === "c5") return report(L("✓ ตั้งสิทธิ์แล้ว · เปิด C5 App → ระบบ → ซ่อนแผนที่เดิมของรถ", "✓ Allowed · open C5 App → ระบบ (System) → ซ่อนแผนที่เดิมของรถ (Hide the factory maps)"));
  if (current === "other") return report(L("ตั้งสิทธิ์ไม่ได้: รถมีผู้ดูแลระบบอยู่แล้ว · ใช้งาน C5 App ส่วนอื่นต่อได้", "Cannot allow it: the car already has a device owner · the rest of C5 App still works"));
  if (current === "unknown") return report(L("ตรวจสอบสิทธิ์ผู้ดูแลระบบไม่ได้ · ลองเชื่อมต่ออีกครั้ง", "Could not read the device owner state · connect again"));
  if (!window.confirm(L("ตั้ง C5 App เป็น Device Owner เพื่อซ่อนและคืนแผนที่เดิมหรือไม่? คุณเปิดหรือปิดการซ่อนใน C5 App ได้", "Make C5 App the Device Owner so it can hide and restore the factory maps? You can turn the hiding on or off in C5 App"))) return;
  report(L("กำลังตั้งสิทธิ์ซ่อนแผนที่เดิม…", "Allowing C5 App to hide the factory maps…"));
  const out = await shell(OWNER_SET_CMD);
  say(out);
  const now = parseOwner(await shell(OWNER_STATE_CMD));
  if (now === "c5") return report(L("✓ ตั้งสิทธิ์แล้ว · เปิด C5 App → ระบบ → ซ่อนแผนที่เดิมของรถ", "✓ Allowed · open C5 App → ระบบ (System) → ซ่อนแผนที่เดิมของรถ (Hide the factory maps)"));
  if (!ownerBlockedByAccount(out)) return report(L("ตั้งสิทธิ์ไม่สำเร็จ · Android อาจจำกัดการตั้งค่านี้เมื่อรถมีบัญชีหรือผู้ใช้อื่น · ดูรายละเอียดการติดตั้ง", "Not allowed · Android may refuse this when the car has an account or another user · see the install details"));
  const types = accountTypes(await shell(ACCOUNTS_CMD).catch(() => "")).join(", ");
  report(L(`ตั้งสิทธิ์ไม่ได้: Android ไม่ยอมเมื่อรถมีบัญชีอยู่แล้ว${types ? ` (${types})` : ""} เช่นบัญชี Google ใน microG · ข้ามขั้นนี้ได้ ฟีเจอร์อื่นใช้ได้ปกติ`,
    `Cannot allow it: Android refuses while the car has an account${types ? ` (${types})` : ""}, such as the Google account in microG · you can skip this step, everything else works`));
}

/** The installer connects, installs, and offers explicit Device Owner setup for native maps. */
export function installerPanel(): HTMLElement {
  const box = el("div", "", "installer");
  const connectBtn = button(L("เชื่อมต่อรถ", "Connect to the car"), connect);
  connectBtn.className = "primary";
  installBtn.hidden = grantBtn.hidden = true;
  ownerBtn.hidden = true;
  const details = el("details");
  const copy = el("button", L("คัดลอกบันทึก", "Copy the log"));
  copy.onclick = async () => {
    try {
      await navigator.clipboard.writeText(log.textContent ?? "");
      copy.textContent = L("คัดลอกแล้ว", "Copied");
    } catch {
      copy.textContent = L("เลือกข้อความในบันทึกแล้วคัดลอก", "Select the log text and copy it");
    }
  };
  details.append(el("summary", L("ดูรายละเอียดการติดตั้ง", "See the install details")), copy, log);
  box.append(phase, connectBtn, status, installBtn, grantBtn, ownerBtn, details);
  if (!navigator.usb) report(NO_USB);
  return box;
}
