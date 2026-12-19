import { defineConfig } from 'vite'
export default defineConfig({
  server:{host:'127.0.0.1',proxy:{'/api':'http://127.0.0.1:8081'}},
  build:{outDir:'../src/main/resources/static',emptyOutDir:true}
})
