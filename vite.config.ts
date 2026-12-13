import { svelte } from "@sveltejs/vite-plugin-svelte";
import { defineConfig } from "vite";

export default defineConfig({
  root: "ui",
  base: "./",
  plugins: [svelte()],
  build: {
    outDir: "dist",
    emptyOutDir: true,
    target: process.env.FLECTEN_ANDROID === "1" ? "chrome110" : "chrome130",
  },
  server: {
    port: 5173,
    strictPort: true,
    watch: { ignored: ["**/.svelte-check/**"] },
  },
});
