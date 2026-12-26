import react from '@vitejs/plugin-react'
import { defineConfig, loadEnv } from 'vite'
import { viteStaticCopy } from 'vite-plugin-static-copy'

export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), '')
  const backend = { target: env.KB_PROXY_TARGET || 'http://127.0.0.1:38080', changeOrigin: true }
  const documentation = { target: backend.target, changeOrigin: false }
  const proxy = { '/api': backend, '/v3/api-docs': documentation, '/swagger-ui': documentation }
  return {
    plugins: [
      react(),
      viteStaticCopy({
        targets: ['cmaps', 'standard_fonts', 'wasm', 'iccs'].map(name => ({
          src: `node_modules/pdfjs-dist/${name}`, dest: 'pdfjs',
        })),
      }),
    ],
    server: { host: '127.0.0.1', port: 5173, proxy },
    preview: { host: '127.0.0.1', proxy },
  }
})
