#!/usr/bin/env python3
"""Lowers the inline script of web-src/index.html for older Android WebViews (Chrome 70+)
and writes app/src/main/assets/index.html. Needs: npm i esbuild (path in ESBUILD env or `npx esbuild`)."""
import re, subprocess, os, sys
root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
src = open(os.path.join(root, 'web-src/index.html')).read()
m = list(re.finditer(r'<script>(.*?)</script>', src, re.S))[-1]
esb = os.environ.get('ESBUILD', 'npx esbuild')
r = subprocess.run(esb.split() + ['--loader=js', '--target=chrome70'], input=m.group(1), capture_output=True, text=True)
if r.returncode: sys.exit(r.stderr)
out = src[:m.start(1)] + r.stdout + src[m.end(1):]
open(os.path.join(root, 'app/src/main/assets/index.html'), 'w').write(out)
print('built', len(out))
