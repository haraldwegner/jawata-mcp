// download.js: the download list of the jawata-ide page (docs/download.html).
// A plain browser module: no build step, no third-party code, no network call except the
// version.json of this same site. Loaded by <script type="module" src="download.js">.

const PLATFORM_LABELS = {
  'linux-x64': 'Linux (x64)',
  'macos-arm64': 'macOS (Apple silicon)',
  'macos-x64': 'macOS (Intel)',
  'windows-x64': 'Windows (x64)',
};

const NO_RELEASE = 'jawata-ide has not been released yet';
const READ_FAILED = 'The download list could not be read. Try again later.';

function escapeHtml(value) {
  return String(value)
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;');
}

/**
 * Renders the download list from a parsed version.json.
 *
 * With no `ide` key, or an `ide.files` object with no entries, returns the plain text
 * "jawata-ide has not been released yet" and no list row. Otherwise returns one <li> row per
 * platform in `ide.files`: the link to its download, its sha256, a link to LICENSE.txt, the
 * word AGPL and a link to the source tag. Every value put into the HTML is escaped.
 *
 * @param {object} version the parsed docs/version.json
 * @returns {string} the HTML for the download list, or the no-release text
 */
export function renderDownloads(version) {
  const ide = version && version.ide;
  const files = ide && ide.files;
  if (!files || typeof files !== 'object' || Object.keys(files).length === 0) {
    return NO_RELEASE;
  }
  const source = escapeHtml(ide.sourceTag);
  const rows = Object.keys(files).map((platform) => {
    const file = files[platform];
    const label = escapeHtml(PLATFORM_LABELS[platform] || platform);
    const url = escapeHtml(file.url);
    const sha = escapeHtml(file.sha256);
    return `<li><a href="${url}">${label}</a> sha256 ${sha} · <a href="LICENSE.txt">LICENSE.txt</a> · AGPL 3.0 · <a href="${source}">source</a></li>`;
  });
  return `<ul>${rows.join('')}</ul>`;
}

if (typeof document !== 'undefined') {
  const target = document.getElementById('downloads');
  fetch('version.json', { cache: 'no-store' })
    .then((response) => {
      if (!response.ok) throw new Error(`version.json: ${response.status}`);
      return response.json();
    })
    .then((version) => {
      target.innerHTML = renderDownloads(version);
    })
    .catch(() => {
      target.textContent = READ_FAILED;
    });
}
