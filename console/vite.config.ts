import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

export default defineConfig({
  plugins: [vue()],
  server: {
    port: 5178,
    proxy: {
      '/v1': {
        target: 'http://localhost:9008',
        changeOrigin: true,
      },
    },
  },
  build: {
    outDir: 'dist',
    sourcemap: false,
    chunkSizeWarningLimit: 1100,
    rolldownOptions: {
      output: {
        codeSplitting: {
          groups: [
            { name: 'vendor-element', test: /node_modules[\\/]element-plus/ },
            { name: 'vendor-icons', test: /node_modules[\\/]@element-plus[\\/]icons-vue/ },
            { name: 'vendor-codemirror', test: /node_modules[\\/](@codemirror|@lezer|yaml)/ },
            { name: 'vendor-pqc', test: /node_modules[\\/]@noble[\\/]/ },
            { name: 'vendor-vue', test: /node_modules[\\/](vue|@vue)[\\/]/ },
          ],
        },
      },
    },
  },
})
