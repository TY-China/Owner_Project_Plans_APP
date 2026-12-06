import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

// 开发时后端跑在 127.0.0.1:8080，Vite 代理 /api 过去，避免 CORS 与相对路径两套逻辑。
// 生产环境 web/dist 被 go:embed 进二进制，同源，无需任何代理配置。
export default defineConfig({
  plugins: [vue()],
  build: {
    outDir: 'dist',
    emptyOutDir: true,
    chunkSizeWarningLimit: 1200,
  },
  server: {
    port: 5173,
    proxy: {
      '/api': { target: 'http://127.0.0.1:8080', changeOrigin: true },
      '/healthz': { target: 'http://127.0.0.1:8080', changeOrigin: true },
    },
  },
})
