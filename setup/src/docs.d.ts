// @docs is a Vite alias (vite.config.ts); its Markdown comes in as text via ?raw.
declare module "@docs/*" { const text: string; export default text; }
