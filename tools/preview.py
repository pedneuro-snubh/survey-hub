#!/usr/bin/env python3
"""Preview the patient survey screens in a desktop browser. No tablet needed.

    python3 tools/preview.py            # then open the printed URL
    python3 tools/preview.py --port 9000

The page is the same renderer the tablet shows (patient/src/main/assets/web),
reading the same survey files (config/surveys). Answers are printed to the
browser console instead of being saved. URL parameters:

    surveys=HA-DAYS,BISQ-R   which surveys, in order
    lang=ko                  starting language
"""
import argparse
import http.server
import os
import posixpath
import urllib.parse

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ROUTES = {  # same layout the app serves at https://appassets.androidplatform.net/static/
    "/static/web/": os.path.join(ROOT, "patient", "src", "main", "assets", "web"),
    "/static/": os.path.join(ROOT, "config"),
}


class Handler(http.server.SimpleHTTPRequestHandler):
    def translate_path(self, path):
        path = posixpath.normpath(urllib.parse.unquote(urllib.parse.urlsplit(path).path))
        for prefix, folder in ROUTES.items():
            p = prefix.rstrip("/")
            if path == p or path.startswith(p + "/"):
                rest = path[len(p):].lstrip("/")
                full = os.path.normpath(os.path.join(folder, rest))
                if full == folder or full.startswith(folder + os.sep):
                    return full
        return os.path.join(ROOT, "__not_found__")

    def end_headers(self):
        self.send_header("Cache-Control", "no-store")  # edits show on reload
        super().end_headers()


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--port", type=int, default=8765)
    args = ap.parse_args()
    url = f"http://localhost:{args.port}/static/web/survey.html?surveys=HA-DAYS,BISQ-R&lang=en"
    print(f"Serving on {url}\n(Ctrl+C to stop)")
    http.server.ThreadingHTTPServer(("127.0.0.1", args.port), Handler).serve_forever()


if __name__ == "__main__":
    main()
