import { defineConfig, loadEnv } from 'vite'
import react from '@vitejs/plugin-react'
import { fileURLToPath } from 'node:url'

const envDir = fileURLToPath(new URL('..', import.meta.url))

export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, envDir, 'VITE_')
  const target = env.VITE_BACKEND_PROXY_TARGET || 'http://localhost:8080'
  return {
    plugins: [react()],
    envDir,
    server: {
      proxy: {
        '/api': { target, changeOrigin: true, rewrite: path => path.replace(/^\/api/, '') },
        '/ws': { target, ws: true },
      },
    },
  }
})
