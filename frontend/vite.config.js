import { defineConfig, transformWithEsbuild } from 'vite'
import vue from '@vitejs/plugin-vue'
import { firstVodSegment, readLimited } from './src/episode-preload.js'
import { isFacebookBrowser } from './src/facebook-inline.js'
import { startLanding } from './landing-start.js'
import { heroSizes, posterCandidates } from './src/poster-sizes.js'
import { isFirstEpisodeLanding, isPublicFirstManifest, preferAndroidMse } from './src/hls-loader.js'

export default defineConfig({
  // 生产更新包可使用独立、不可变的 CDN 发布目录；本地开发仍使用本站路径。
  base: process.env.VITE_ASSET_BASE || '/',
  plugins: [vue(), {
    name: 'frontend-brand',
    transformIndexHtml(html) {
      const name = (process.env.VITE_SITE_NAME || 'NOVA').trim() || 'NOVA'
      const escaped = name.replace(/[&<>"']/g, character => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[character]))
      return html.replace(/\bNOVA\b/g, escaped)
    }
  }, {
    name: 'first-episode-landing',
    apply: 'build',
    async transformIndexHtml(html, { bundle }) {
      const chunks = Object.values(bundle).filter(file => file.type === 'chunk')
      // Follow static imports only. The viewer, home catalog and admin have
      // different startup paths. Never pull a lazy panel into another entry.
      const url = file => (process.env.VITE_ASSET_BASE || '/').replace(/\/?$/, '/') + file
      function resources(component, excluded = []) {
        const root = chunks.find(file => file.moduleIds.some(id => id.endsWith('/src/' + component + '.vue')))
        if (!root) throw new Error('Missing preload entry: ' + component)
        const startup = new Set()
        function collect(chunk) {
          if (!chunk || chunk.isEntry || startup.has(chunk) || excluded.includes(url(chunk.fileName))) return
          startup.add(chunk)
          for (const dependency of chunk.imports) collect(bundle[dependency])
        }
        collect(root)
        return {
          js: [...startup].map(chunk => url(chunk.fileName)),
          css: [...new Set([...startup].flatMap(chunk => [...chunk.viteMetadata.importedCss]))].map(url)
        }
      }
      const app = resources('App')
      const hls = chunks.find(file => file.name === 'hls')
      const androidHls = chunks.find(file => file.moduleIds.some(id => id.endsWith('/hls.js/dist/hls.light.mjs')))
      if (!hls || !androidHls) throw new Error('Missing HLS module')
      const files = {
        sameOriginApi: !process.env.VITE_API_BASE,
        ...app, heroSizes,
        catalog: resources('CatalogShowcase', app.js),
        admin: resources('AdminApp'),
        hls: url(hls.fileName), androidHls: url(androidHls.fileName)
      }
      const source = `(${startLanding})(${isFirstEpisodeLanding},${JSON.stringify(files)},${isPublicFirstManifest},${posterCandidates},${preferAndroidMse},${firstVodSegment},${readLimited},${isFacebookBrowser})`
      const { code } = await transformWithEsbuild(source, 'landing-start.js', { minify: true, target: 'es2018' })
      if (!html.includes('<!-- first-episode-start -->')) throw new Error('Missing first episode placeholder')
      return html.replace('<!-- first-episode-start -->', () => `<script id="first-episode-start">${code}</script>`)
    }
  }],
  // Cache the shared runtime independently of the route and player entry hashes.
  // Keep HLS, payments, catalog and admin modules in their own on-demand chunks.
  build: {
    rollupOptions: {
      output: {
        onlyExplicitManualChunks: true,
        manualChunks(id) {
          if (/\/node_modules\/(?:vue|@vue|@vueuse)\//.test(id) || id.includes('plugin-vue:export-helper')) return 'vue'
        }
      }
    }
  },
  server: {
    port: 5173,
    proxy: {
      '/api': 'http://localhost:8085',
      '/oauth2': 'http://localhost:8085',
      '/login': 'http://localhost:8085'
    }
  }
})
