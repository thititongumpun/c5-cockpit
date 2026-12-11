// @docs is a Vite alias (vite.config.ts); its Markdown comes in as text via ?raw.
declare module "@docs/*" { const text: string; export default text; }
declare const __STORE_BASE__: string; // vite.config.ts define
