import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";

// Served by the ImageGen backend at /app/ (see backend/app.py, web_app()).
export default defineConfig({
  base: "/app/",
  plugins: [react()],
  build: { outDir: "dist", emptyOutDir: true, chunkSizeWarningLimit: 900 },
  server: { proxy: { "/api": process.env.IMGGEN_URL || "http://127.0.0.1:8090" } },
});
