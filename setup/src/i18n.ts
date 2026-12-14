// Two languages, chosen once per page load: saved choice, else the browser's language.
export type Lang = "th" | "en";
const saved = localStorage.getItem("c5.lang");
export const lang: Lang = saved === "en" || saved === "th" ? saved : navigator.languages.some((l) => l.toLowerCase().startsWith("th")) ? "th" : "en"; // Thai owners often keep the phone in English with Thai second
export const L = (th: string, en: string): string => (lang === "en" ? en : th);
// shortcut: a reload drops the USB connection, change to a re-render if people switch language mid-install
export const setLang = (l: Lang) => { localStorage.setItem("c5.lang", l); location.reload(); };
