// Safe Web/PWA deployment wrapper for https://cartera-movil.expo.app
// Prevents publishing a corrupted dist/index.html (e.g. from concurrent `eas update` overwriting dist/).
const fs = require('node:fs');
const path = require('node:path');
const { execSync } = require('node:child_process');

const mobileRoot = path.resolve(__dirname, '..');
const distDir = path.join(mobileRoot, 'dist');
const indexPath = path.join(distDir, 'index.html');

function validateDistHtml() {
  if (!fs.existsSync(indexPath)) {
    throw new Error('ABORT: mobile/dist/index.html does not exist.');
  }
  const html = fs.readFileSync(indexPath, 'utf8');
  if (html.includes('%WEB_TITLE%') || html.includes('%LANG_ISO_CODE%')) {
    throw new Error('ABORT: mobile/dist/index.html contains unsubstituted Expo template placeholders (%WEB_TITLE% / %LANG_ISO_CODE%).');
  }
  const scriptMatch = html.match(/<script[^>]+src="(\/_expo\/static\/js\/web\/[^"]+\.js)"/);
  if (!scriptMatch) {
    throw new Error('ABORT: mobile/dist/index.html is missing the /_expo/static/js/web/*.js <script> tag (white-screen risk).');
  }
  const bundleRel = scriptMatch[1].replace(/^\//, '');
  const bundleAbs = path.join(distDir, bundleRel);
  if (!fs.existsSync(bundleAbs)) {
    throw new Error(`ABORT: Referenced JS bundle ${bundleRel} does not exist in mobile/dist/.`);
  }
  const sizeBytes = fs.statSync(bundleAbs).size;
  if (sizeBytes < 500_000) {
    throw new Error(`ABORT: Referenced JS bundle ${bundleRel} is unexpectedly small (${sizeBytes} bytes).`);
  }
  return { bundlePath: scriptMatch[1], sizeBytes };
}

if (process.argv.includes('--verify-only')) {
  const res = validateDistHtml();
  console.log(`✅ deploy-web-safe.cjs: dist/index.html verified (${res.bundlePath}, ${(res.sizeBytes / 1024 / 1024).toFixed(2)} MB)`);
  process.exit(0);
}

fs.rmSync(distDir, { recursive: true, force: true });
execSync('npx expo export --platform web', { cwd: mobileRoot, stdio: 'inherit' });
const verified = validateDistHtml();
console.log(`✅ Pre-deploy HTML check PASSED: ${verified.bundlePath} (${(verified.sizeBytes / 1024 / 1024).toFixed(2)} MB)`);
execSync('npx eas-cli deploy --prod', { cwd: mobileRoot, stdio: 'inherit' });
