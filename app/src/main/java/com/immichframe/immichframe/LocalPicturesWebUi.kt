package com.immichframe.immichframe

import android.content.Context
import java.net.URLEncoder

/**
 * The little management page served by [RpcHttpServer] at http://&lt;frame&gt;:53287/.
 * Deliberately plain: no external assets, works offline in any browser.
 */
object LocalPicturesWebUi {

    fun render(context: Context, store: LocalImageStore, notice: String?): String {
        val folder = store.folder()
        val pictures = store.list()
        val totalBytes = pictures.sumOf { it.size }
        val enabled = LocalImageSettings.isEnabled(context)
        val mix = LocalImageSettings.mix(context)

        val html = StringBuilder()
        html.append(
            """
            <!doctype html>
            <html lang="en">
            <head>
            <meta charset="utf-8">
            <meta name="viewport" content="width=device-width, initial-scale=1">
            <title>Local pictures · ImmichFrame</title>
            <style>
            :root { --paper:#f4f1ea; --ink:#161512; --muted:#6f6a5f; --line:#d5cfc2; --accent:#bf3f1f; }
            * { box-sizing: border-box; }
            html { background: var(--paper); }
            body { margin: 0 auto; max-width: 1040px; padding: 40px 28px 72px; color: var(--ink);
                   font: 14px/1.55 ui-monospace, SFMono-Regular, Menlo, Consolas, monospace; }
            header { display:flex; flex-wrap:wrap; align-items:flex-end; justify-content:space-between;
                     gap:16px; border-bottom:1px solid var(--ink); padding-bottom:20px; margin-bottom:28px; }
            .kicker { margin:0 0 8px; font-size:10px; letter-spacing:.22em; text-transform:uppercase;
                      color:var(--muted); }
            h1 { margin:0; font-family: Georgia, 'Times New Roman', serif; font-weight:400;
                 font-size: clamp(34px, 6vw, 56px); line-height:.95; letter-spacing:-.02em; }
            .folder { margin:0; color:var(--muted); font-size:11px; text-align:right; }
            .folder strong { color:var(--ink); font-weight:500; }
            section { border-bottom:1px solid var(--line); padding:22px 0 26px; }
            section:last-of-type { border-bottom:0; }
            h2 { margin:0 0 14px; font-size:10px; letter-spacing:.2em; text-transform:uppercase;
                 font-weight:600; }
            .row { display:flex; flex-wrap:wrap; align-items:center; gap:18px 26px; }
            label { display:inline-flex; align-items:center; gap:8px; }
            input[type=range] { accent-color: var(--accent); width:180px; }
            output { min-width:4ch; color:var(--accent); }
            button { font:inherit; font-size:11px; letter-spacing:.08em; text-transform:uppercase;
                     background:none; border:0; border-bottom:1px solid var(--ink); padding:2px 0;
                     color:var(--ink); cursor:pointer; }
            button:hover { color:var(--accent); border-color:var(--accent); }
            input[type=file] { font:inherit; font-size:12px; max-width:100%; }
            input[type=file]::file-selector-button { font:inherit; font-size:11px; text-transform:uppercase;
                     letter-spacing:.08em; background:none; border:1px solid var(--ink); padding:6px 10px;
                     margin-right:12px; cursor:pointer; }
            .status { min-height:1.5em; margin:10px 0 0; color:var(--muted); font-size:11px; }
            .section-head { display:flex; align-items:baseline; justify-content:space-between; gap:16px; }
            .grid { display:grid; grid-template-columns:repeat(auto-fill, minmax(150px, 1fr));
                    gap:22px 16px; margin-top:16px; }
            figure { margin:0; min-width:0; }
            .thumb { display:block; aspect-ratio:4/3; background:#e6e1d6; overflow:hidden; }
            .thumb img { width:100%; height:100%; object-fit:cover; display:block; }
            figcaption { padding-top:8px; }
            .name { display:block; white-space:nowrap; overflow:hidden; text-overflow:ellipsis;
                    font-size:11px; }
            .meta { display:flex; justify-content:space-between; align-items:baseline; gap:8px;
                    color:var(--muted); font-size:10px; }
            .meta form { margin:0; }
            .notice { border-left:2px solid var(--accent); padding-left:12px; color:var(--accent);
                      margin:0 0 20px; font-size:12px; }
            .empty { padding:56px 0; }
            .empty p { color:var(--muted); max-width:46ch; }
            footer { margin-top:40px; color:var(--muted); font-size:10px; letter-spacing:.06em; }
            @media (max-width:600px) { body { padding:28px 18px 56px; } .folder { text-align:left; } }
            </style>
            </head>
            <body>
            <header>
              <div>
                <p class="kicker">ImmichFrame</p>
                <h1>Local pictures</h1>
              </div>
            """.trimIndent()
        )

        html.append("<p class=\"folder\">")
        if (folder == null) {
            html.append("NO FOLDER SELECTED")
        } else {
            html.append("FOLDER<br><strong>").append(escapeHtml(folder.displayName)).append("</strong>")
            html.append(" · ").append(pictures.size).append(" pictures")
            html.append(" · ").append(formatBytes(totalBytes))
        }
        html.append("</p></header>\n")

        if (!notice.isNullOrBlank()) {
            html.append("<p class=\"notice\">").append(escapeHtml(notice)).append("</p>\n")
        }

        if (folder == null) {
            html.append(
                """
                <section class="empty">
                  <h2>No folder</h2>
                  <p>Open ImmichFrame settings on the frame and pick a folder under
                  “Local Pictures” (use “Browse Device Folders” if the system folder picker
                  is missing). This page can then list, upload and delete them, and mix them
                  into the slideshow with your Immich pictures.</p>
                </section>
                """.trimIndent()
            )
        } else {
            html.append(
                """
                <section>
                  <h2>Slideshow</h2>
                  <form method="post" action="/local/settings">
                    <div class="row">
                      <label><input type="checkbox" name="enabled" value="1" ${if (enabled) "checked" else ""}>
                        Mix with cloud pictures</label>
                      <label>Local share
                        <input type="range" name="mix" min="0" max="100" value="$mix"
                          oninput="this.nextElementSibling.value = this.value + '%'">
                        <output>$mix%</output>
                      </label>
                      <button type="submit">Save</button>
                    </div>
                  </form>
                </section>

                <section>
                  <h2>Upload</h2>
                  <form id="upload" method="post" action="/local/upload" enctype="multipart/form-data">
                    <div class="row">
                      <input id="file" type="file" name="file" accept="image/*" multiple required>
                      <button type="submit">Upload</button>
                    </div>
                  </form>
                  <p class="status" id="status"></p>
                </section>
                """.trimIndent()
            )

            html.append("<section>\n<div class=\"section-head\"><h2>Library</h2>")
            if (pictures.isNotEmpty()) {
                html.append(
                    "<form method=\"post\" action=\"/local/clear\" " +
                            "onsubmit=\"return confirm('Delete every local picture?')\">" +
                            "<button type=\"submit\">Delete all</button></form>"
                )
            }
            html.append("</div>\n")

            if (pictures.isEmpty()) {
                html.append("<p class=\"status\">This folder has no pictures yet. Upload some above.</p>\n")
            } else {
                html.append("<div class=\"grid\">\n")
                for (picture in pictures) {
                    val encoded = encode(picture.name)
                    val escaped = escapeHtml(picture.name)
                    html.append(
                        """
                        <figure>
                          <a class="thumb" href="/local/full?name=$encoded" target="_blank" rel="noopener">
                            <img src="/local/thumb?name=$encoded" alt="$escaped" loading="lazy">
                          </a>
                          <figcaption>
                            <span class="name" title="$escaped">$escaped</span>
                            <div class="meta">${formatBytes(picture.size)}
                              <form method="post" action="/local/delete"
                                onsubmit="return confirm('Delete this picture?')">
                                <input type="hidden" name="name" value="$escaped">
                                <button type="submit">Delete</button>
                              </form>
                            </div>
                          </figcaption>
                        </figure>
                        """.trimIndent()
                    )
                }
                html.append("</div>\n")
            }
            html.append("</section>\n")
        }

        html.append(
            """
            <footer>IMMICHFRAME · LOCAL PICTURES · PORT 53287</footer>
            """.trimIndent()
        )

        if (folder != null) {
            html.append(
                """
                <script>
                (function () {
                  var form = document.getElementById('upload');
                  if (!form) return;
                  form.addEventListener('submit', async function (event) {
                    event.preventDefault();
                    var files = document.getElementById('file').files;
                    var status = document.getElementById('status');
                    for (var i = 0; i < files.length; i++) {
                      status.textContent = 'Uploading ' + (i + 1) + ' / ' + files.length + '…';
                      var data = new FormData();
                      data.append('file', files[i]);
                      var response = await fetch('/local/upload', { method: 'POST', body: data });
                      if (!response.ok) {
                        status.textContent = 'Upload failed: ' + files[i].name;
                        return;
                      }
                    }
                    window.location.href = '/';
                  });
                })();
                </script>
                """
            )
        }
        html.append("</body>\n</html>\n")
        return html.toString()
    }

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

    private fun escapeHtml(value: String): String = value
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&#39;")

    fun formatBytes(bytes: Long): String {
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        var value = bytes.toDouble()
        var unit = 0
        while (value >= 1024 && unit < units.lastIndex) {
            value /= 1024
            unit++
        }
        return String.format(java.util.Locale.getDefault(), "%.1f %s", value, units[unit])
    }
}
