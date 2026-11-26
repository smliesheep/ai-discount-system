import { fileURLToPath, URL } from 'node:url'
import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

/**
 * Vite 配置。
 *
 * dev proxy：`/api` → `http://localhost:8080`（后端 Spring Boot）。
 * 之所以走代理而不是让浏览器直连 8080，是为了让前端代码里的请求地址始终是
 * 同源的 `/api/...`——这样 localStorage 里的 token、Cookie 与生产 Nginx
 * 反向代理保持一致，无需区分两套环境。
 *
 * 注：在部分受限环境（禁止 Node 以管道派生子进程）中，Vite 加载本配置时会因
 * esbuild 启动子进程而报 `spawn EPERM`，导致 dev/build 都无法启动。
 * 这不是项目代码问题——请在正常环境执行 `npm run dev` / `npm run build`。
 */
export default defineConfig({
  plugins: [vue()],
  resolve: {
    alias: {
      '@': fileURLToPath(new URL('./src', import.meta.url)),
    },
  },
  server: {
    port: 5173,
    host: '127.0.0.1',
    proxy: {
      '/api': {
        target: 'http://localhost:8080',
        changeOrigin: true,
        // SSE（/api/ai/chat/stream）必须关闭代理侧缓冲与压缩，
        // 否则"逐字输出"会被攒成一整块再返回。
        ws: false,
        configure: (proxy) => {
          proxy.on('proxyRes', (proxyRes) => {
            const contentType = String(proxyRes.headers['content-type'] || '')
            if (contentType.includes('text/event-stream')) {
              proxyRes.headers['x-accel-buffering'] = 'no'
              delete proxyRes.headers['content-encoding']
            }
          })
        },
      },
    },
  },
  build: {
    outDir: 'dist',
    chunkSizeWarningLimit: 1600,
    rollupOptions: {
      output: {
        manualChunks: {
          vue: ['vue', 'vue-router', 'pinia'],
          element: ['element-plus'],
        },
      },
    },
  },
})
