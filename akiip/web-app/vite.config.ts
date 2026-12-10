import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

// Day 28: in development the app runs on http://localhost:5173 and every /api call goes to the API gateway (Day 27).
// In production `npm run build` writes dist/, which the gateway serves itself at http://localhost:8080.
export default defineConfig({
  plugins: [react()],
  server: {
    port: 5173,
    proxy: {
      '/api': { target: 'http://localhost:8080', changeOrigin: false },
    },
  },
});
