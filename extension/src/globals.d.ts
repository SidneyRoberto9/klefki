// WebExtension namespace (chrome.*; Firefox MV3 exposes it too). Untyped on purpose: no @types dependency.
declare const chrome: any;
// esbuild `text` loader: the content script inlines ui.css to take the design tokens into its shadow root.
declare module "*.css" {
  const text: string;
  export default text;
}
