// Two languages, chosen once per page load: English unless the visitor picked ไทย (owner 2026-12-29: default English).
export type Lang = "th" | "en";
export const lang: Lang = localStorage.getItem("c5.lang") === "th" ? "th" : "en";
export const L = (th: string, en: string): string => (lang === "en" ? en : th);
// shortcut: a reload drops the USB connection, change to a re-render if people switch language mid-install
export const setLang = (l: Lang) => { localStorage.setItem("c5.lang", l); location.reload(); };
