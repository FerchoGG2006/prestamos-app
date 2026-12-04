const fs = require('node:fs');
const path = require('node:path');
const assert = require('node:assert/strict');

const publicDir = path.join(__dirname, '../public');
const indexPath = path.join(publicDir, 'index.html');
const manifestPath = path.join(publicDir, 'manifest.json');

assert.ok(fs.existsSync(indexPath), 'mobile/public/index.html debe existir para servir metadatos iOS estáticos');
const html = fs.readFileSync(indexPath, 'utf8');

assert.ok(html.includes('rel="apple-touch-icon" sizes="180x180"'), 'index.html debe incluir <link rel="apple-touch-icon" sizes="180x180">');
assert.ok(html.includes('/apple-touch-icon-180x180.png'), 'index.html debe apuntar a /apple-touch-icon-180x180.png');
assert.ok(html.includes('rel="apple-touch-icon-precomposed"'), 'index.html debe incluir apple-touch-icon-precomposed');
assert.ok(html.includes('name="apple-mobile-web-app-capable" content="yes"'), 'index.html debe incluir apple-mobile-web-app-capable');
assert.ok(html.includes('name="apple-mobile-web-app-title" content="Kredia"'), 'index.html debe incluir apple-mobile-web-app-title=Kredia');
assert.ok(html.includes('rel="manifest" href="/manifest.json'), 'index.html debe enlazar manifest.json');
assert.ok(html.includes('<div id="root"></div>'), 'index.html debe conservar #root para Expo Web');

const expectedIcons = [
  ['apple-touch-icon.png', 180],
  ['apple-touch-icon-precomposed.png', 180],
  ['apple-touch-icon-180x180.png', 180],
  ['apple-touch-icon-180x180-precomposed.png', 180],
  ['apple-touch-icon-167x167.png', 167],
  ['apple-touch-icon-152x152.png', 152],
  ['icon-192.png', 192],
  ['icon-512.png', 512],
];

for (const [filename, expectedSize] of expectedIcons) {
  const fullPath = path.join(publicDir, filename);
  assert.ok(fs.existsSync(fullPath), `Falta ícono iOS/PWA: ${filename}`);
  const buf = fs.readFileSync(fullPath);
  assert.equal(buf.toString('hex', 0, 8), '89504e470d0a1a0a', `${filename} debe ser PNG válido`);
  const width = buf.readUInt32BE(16);
  const height = buf.readUInt32BE(20);
  const colorType = buf[25];
  assert.equal(width, expectedSize, `${filename} width debe ser ${expectedSize}`);
  assert.equal(height, expectedSize, `${filename} height debe ser ${expectedSize}`);
  assert.equal(colorType, 2, `${filename} debe ser RGB opaco (colorType=2, sin transparencia) para iOS WebClip`);
}

const manifest = JSON.parse(fs.readFileSync(manifestPath, 'utf8'));
assert.equal(manifest.name, 'Kredia');
assert.ok(Array.isArray(manifest.icons) && manifest.icons.length >= 3, 'manifest.json debe declarar 180, 192 y 512');

console.log('✅ test-ios-webclip.cjs: ALL PASSED (static HTML + 8 opaque RGB PNG icons verified)');
