import { fileURLToPath, URL } from 'node:url'

import { defineConfig, loadEnv } from 'vite'
import vue from '@vitejs/plugin-vue'
import vueDevTools from 'vite-plugin-vue-devtools'
import ElementPlus from 'unplugin-element-plus/vite'
import tailwindcss from '@tailwindcss/vite'
import svgLoader from 'vite-svg-loader'

// https://vite.dev/config/
export default defineConfig(({ mode }) => ({
  // 配置scss，下载命令为npm install -D sass
  // 下载命令npm install tailwindcss @tailwindcss/vite
  // 下载命令npm install vite-svg-loader --save-dev
  // npm i bootstrap@5.3.0-alpha1
  plugins: [vue(), vueDevTools(), ElementPlus({}), tailwindcss(), svgLoader()],
  resolve: {
    alias: {
      '@': fileURLToPath(new URL('./src', import.meta.url)),
    },
  },
  optimizeDeps: {
    // 预构建聊天 Markdown 解析器和按需注入的组件样式。
    include: ['markdown-it', 'element-plus/es/components/check-tag/style/css'],
  },
  envPrefix: 'APP_',
  server: {
    proxy: {
      '/ai-api': {
        target: loadEnv(mode, process.cwd(), 'AI_').AI_PROXY_TARGET || 'http://127.0.0.1:8000',
        changeOrigin: true,
        rewrite: (path) => path.replace(/^\/ai-api/, ''),
      },
    },
  },
}))
