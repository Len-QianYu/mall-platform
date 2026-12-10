import { fileURLToPath, URL } from 'node:url'
import { globSync } from 'node:fs'
import { createRequire } from 'node:module'
import { dirname } from 'node:path'

import { defineConfig, loadEnv } from 'vite'
import vue from '@vitejs/plugin-vue'
import vueDevTools from 'vite-plugin-vue-devtools'
import ElementPlus from 'unplugin-element-plus/vite'
import tailwindcss from '@tailwindcss/vite'
import svgLoader from 'vite-svg-loader'

// 样式入口没有类型声明，按实际文件枚举，避免包导出映射遗漏它们。
const elementPlusRoot = dirname(createRequire(import.meta.url).resolve('element-plus/package.json'))
const elementPlusStyles = globSync('es/components/*/style/css.mjs', { cwd: elementPlusRoot }).map(
  (style) => `element-plus/${style.replaceAll('\\', '/').replace(/\.mjs$/, '')}`,
)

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
    // 按需样式在页面转换时才注入；提前构建全部样式，避免首次跳转触发重新优化。
    include: ['markdown-it', ...elementPlusStyles],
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
