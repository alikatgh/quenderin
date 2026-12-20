import { defineConfig } from 'astro/config';
import react from '@astrojs/react';
import tailwindcss from '@tailwindcss/vite';

export default defineConfig({
  site: 'https://quenderin.org',
  output: 'static',
  outDir: '../website',
  publicDir: './public',
  trailingSlash: 'never',
  integrations: [react()],
  build: {
    format: 'file',
    assets: '_astro',
  },
  vite: {
    plugins: [tailwindcss()],
    build: {
      cssCodeSplit: true,
    },
  },
});
