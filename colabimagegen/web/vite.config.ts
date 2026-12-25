import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";
import pkg from "./package.json";

// Served by the ImageGen backend at /app/ (see backend/app.py, web_app()).
export default defineConfig({
  base: "/app/",
  plugins: [react()],
  define: { __APP_VERSION__: JSON.stringify(pkg.version) },
  build: { outDir: "dist", emptyOutDir: true, chunkSizeWarningLimit: 900 },
  server: { proxy: { "/api": process.env.IMGGEN_URL || "http://127.0.0.1:8090" } },
});
