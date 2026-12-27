import { test } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import { renderDownloads } from './download.js';

const docs = path.dirname(fileURLToPath(import.meta.url));
const repo = path.resolve(docs, '..');
const testFile = path.join(docs, 'download.test.mjs');
const copyScript = path.join(repo, 'build', 'copy-licence.sh');

const SOURCE_TAG = 'https://jawata.org/source/ide-1.0.0';
const SHA = 'a'.repeat(64);
const OTHER_SHA = 'b'.repeat(64);

function ideWith(files) {
  return { version: '4.6.44', minimumJava: 21, ide: { version: '1.0.0', sourceTag: SOURCE_TAG, files } };
}

const NO_RELEASE = 'jawata-ide has not been released yet';

test('two platforms give one row each with its url, sha256, LICENSE.txt link, AGPL and source tag', () => {
  const html = renderDownloads(ideWith({
    'linux-x64': { url: 'https://jawata.org/dl/ide-linux-x64.tar.gz', sha256: SHA },
    'windows-x64': { url: 'https://jawata.org/dl/ide-windows-x64.zip', sha256: OTHER_SHA },
  }));
  const rows = html.split('<li>').slice(1);
  assert.equal(rows.length, 2);
  assert.ok(rows[0].includes('href="https://jawata.org/dl/ide-linux-x64.tar.gz"'));
  assert.ok(rows[0].includes(SHA));
  assert.ok(rows[1].includes('href="https://jawata.org/dl/ide-windows-x64.zip"'));
  assert.ok(rows[1].includes(OTHER_SHA));
  for (const row of rows) {
    assert.ok(row.includes('href="LICENSE.txt"'));
    assert.ok(row.includes('AGPL'));
    assert.ok(row.includes(`href="${SOURCE_TAG}"`));
  }
});

test('all four platforms give four rows, and no row lacks a url, a sha256, the licence link, AGPL or the source tag', () => {
  const platforms = ['linux-x64', 'macos-arm64', 'macos-x64', 'windows-x64'];
  const files = Object.fromEntries(platforms.map((p) => [p, { url: `https://jawata.org/dl/${p}.bin`, sha256: SHA }]));
  const html = renderDownloads(ideWith(files));
  const rows = html.split('<li>').slice(1);
  assert.equal(rows.length, 4);
  platforms.forEach((p, i) => {
    assert.ok(rows[i].includes(`href="https://jawata.org/dl/${p}.bin"`), p);
    assert.ok(rows[i].includes(SHA));
    assert.ok(rows[i].includes('href="LICENSE.txt"'));
    assert.ok(rows[i].includes('AGPL'));
    assert.ok(rows[i].includes(`href="${SOURCE_TAG}"`));
  });
});

test('a version file without the ide key, or with an empty files object, gives exactly the no-release text and no row', () => {
  const withoutIde = renderDownloads({ version: '4.6.44', minimumJava: 21 });
  assert.equal(withoutIde, NO_RELEASE);
  assert.ok(!withoutIde.includes('<li'));
  const emptyFiles = renderDownloads(ideWith({}));
  assert.equal(emptyFiles, NO_RELEASE);
  assert.ok(!emptyFiles.includes('<li'));
});

test('a script tag or a double quote in a url or a tag address is escaped: no raw script appears', () => {
  const html = renderDownloads({
    version: '4.6.44',
    ide: {
      version: '1.0.0',
      sourceTag: 'https://jawata.org/source/"x"',
      files: { 'linux-x64': { url: 'https://jawata.org/<script>alert(1)</script>.tar.gz', sha256: SHA } },
    },
  });
  assert.ok(!html.includes('<script>'));
  assert.ok(html.includes('&lt;script&gt;'));
  assert.ok(html.includes('&quot;x&quot;'));
});

test('the real docs/version.json renders the no-release text today', () => {
  const version = JSON.parse(fs.readFileSync(path.join(docs, 'version.json'), 'utf8'));
  assert.equal(renderDownloads(version), NO_RELEASE);
});

test('docs/LICENSE.txt equals the repository LICENSE byte for byte', () => {
  const copy = fs.readFileSync(path.join(docs, 'LICENSE.txt'));
  const original = fs.readFileSync(path.join(repo, 'LICENSE'));
  assert.ok(copy.equals(original));
});

test('copy-licence copies byte for byte, and a missing source exits non-zero and writes no output', () => {
  const dir = fs.mkdtempSync('/tmp/jawata-licence-test-');
  try {
    const out = path.join(dir, 'LICENSE.txt');
    const ok = spawnSync('bash', [copyScript, path.join(repo, 'LICENSE'), out], { encoding: 'utf8' });
    assert.equal(ok.status, 0, ok.stderr);
    assert.ok(fs.readFileSync(out).equals(fs.readFileSync(path.join(repo, 'LICENSE'))));

    const missingOut = path.join(dir, 'missing.txt');
    const missing = spawnSync('bash', [copyScript, path.join(dir, 'no-such-file'), missingOut], { encoding: 'utf8' });
    assert.notEqual(missing.status, 0);
    assert.equal(fs.existsSync(missingOut), false);
  } finally {
    fs.rmSync(dir, { recursive: true, force: true });
  }
});

function walk(dir, out = []) {
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const p = path.join(dir, entry.name);
    if (entry.isDirectory()) {
      if (entry.name !== 'release-notes') walk(p, out);
    } else if (/\.(html|md|txt|json|xml|js|mjs)$/.test(entry.name) && p !== testFile) {
      out.push(p);
    }
  }
  return out;
}

test('no file under docs/ names Open VSX in any letter case', () => {
  for (const file of walk(docs)) {
    assert.doesNotMatch(fs.readFileSync(file, 'utf8'), /open[- ]?vsx/i, file);
  }
});
