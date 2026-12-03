#!/usr/bin/env node
/**
 * Builds the Opalzora Live View brochure files from opalzora-live-view-brochure.html:
 *
 *   opalzora-live-view-brochure.pdf        A4 (210 x 297 mm), two pages          - WhatsApp / email / presentation
 *   opalzora-live-view-page-1.png, -2.png  one image per page (794 x 1123 css px at 2.5x)
 *   opalzora-live-view-brochure-print.pdf  216 x 303 mm = A4 + 3 mm bleed on every side, two pages,
 *                                          TrimBox = A4, BleedBox = MediaBox. No crop marks, no slug. RGB.
 *
 * Usage (from the repository root):
 *   node tools/brochure/build.mjs [--out <folder>] [--only a4|png|print]
 *
 * Needs: Google Chrome (or Playwright's Chromium) and internet access for the Lato web font.
 * It re-uses the Playwright that is already a devDependency of frontend/ (no dependency is added anywhere).
 * Setting the print boxes needs `pypdf` in a Python of your choice, ideally an isolated virtual environment:
 *   python -m venv .venv-brochure && .venv-brochure/Scripts/python -m pip install pypdf
 *   PYTHON=.venv-brochure/Scripts/python node tools/brochure/build.mjs
 */
import { createRequire } from 'node:module';
import { execFileSync } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

const here = path.dirname(fileURLToPath(import.meta.url));
const ROOT = path.resolve(here, '..', '..');
const { chromium } = createRequire(path.join(ROOT, 'frontend', 'package.json'))('@playwright/test');

const args = process.argv.slice(2);
const arg = (name, fallback) => (args.includes(name) ? args[args.indexOf(name) + 1] : fallback);
const OUT = path.resolve(arg('--out', ROOT));
const ONLY = arg('--only', 'all');
const PYTHON = process.env.PYTHON || 'python';
const BLEED_MM = 3;
const HTML_URL = pathToFileURL(path.join(ROOT, 'opalzora-live-view-brochure.html')).href;
fs.mkdirSync(OUT, { recursive: true });

/*
 * Print-only layer. Chrome can only produce page sizes in 0.96 pt steps, so it cannot make exactly 216 x 303 mm.
 * The pages are therefore rendered on a slightly larger sheet (817.28 x 1145.28 css px = 612.96 x 858.96 pt) with the
 * 210 x 297 mm design centred on it; set_boxes.py then crops the MediaBox to exactly 216 x 303 mm (A4 + 3 mm bleed
 * on every side) and sets TrimBox / BleedBox. Elements that run to the page edge are extended into the bleed.
 * Horizontally they may overshoot the sheet (clipped); vertically they must stop at the sheet edge, because content
 * below the page box would spill onto an extra page in paged output.
 */
const SHEET_W_PX = '817.28px';
const SHEET_H_PX = '1145.28px';
const EXT_X = '4mm';
const EXT_B = '11.3px'; // (303mm sheet - 297mm design) / 2 = 11.34px; a hair short of the edge on purpose
const BLEED_CSS = `
  @page { size: ${SHEET_W_PX} ${SHEET_H_PX}; margin: 0; }
  html, body { background: #fff !important; }
  .page { width: ${SHEET_W_PX} !important; height: 303mm !important; margin: 0 !important; /* 303mm = 1145.19px, just inside the 1145.28px page */
          box-shadow: none !important; overflow: hidden !important; zoom: 1 !important; }
  .page > .safe { position: absolute; left: calc((100% - 210mm) / 2); top: calc((100% - 297mm) / 2); width: 210mm; height: 297mm; overflow: visible; }
  .page .safe .ftr { left: -${EXT_X}; right: -${EXT_X}; bottom: -${EXT_B}; height: calc(70px + ${EXT_B});
                     padding: 0 calc(68px + ${EXT_X}) ${EXT_B}; }
  .page.cover .safe .hero .bg { right: -${EXT_X}; }
  .page.cover .safe .rule { right: -${EXT_X}; }
`;

async function newPage(browser, extra = {}) {
  const page = await (await browser.newContext(extra)).newPage();
  return page;
}
async function ready(page) {
  await page.evaluate(() => document.fonts.ready);
  await page.waitForFunction(() => [...document.images].every((i) => i.complete && i.naturalWidth > 0));
  await page.waitForTimeout(800);
}

const browser = await chromium.launch({ channel: 'chrome' }).catch(() => chromium.launch());
try {
  if (ONLY === 'all' || ONLY === 'a4') {
    const page = await newPage(browser);
    await page.goto(HTML_URL);
    await ready(page);
    await page.pdf({ path: path.join(OUT, 'opalzora-live-view-brochure.pdf'), preferCSSPageSize: true, printBackground: true });
    console.log('wrote opalzora-live-view-brochure.pdf (A4)');
  }
  if (ONLY === 'all' || ONLY === 'png') {
    for (const n of [1, 2]) {
      const page = await newPage(browser, { viewport: { width: 794, height: 1123 }, deviceScaleFactor: 2.5 });
      await page.goto(`${HTML_URL}?page=${n}`);
      await ready(page);
      await page.screenshot({ path: path.join(OUT, `opalzora-live-view-page-${n}.png`), clip: { x: 0, y: 0, width: 794, height: 1123 } });
      console.log(`wrote opalzora-live-view-page-${n}.png`);
    }
  }
  if (ONLY === 'all' || ONLY === 'print') {
    const page = await newPage(browser);
    await page.goto(HTML_URL);
    // Pin the hero photo to its current size and position, so that extending the box into the bleed
    // (below) adds picture on the right instead of re-centring / rescaling the photo.
    await page.evaluate(async () => {
      const bg = document.querySelector('.hero .bg');
      const url = getComputedStyle(bg).backgroundImage.match(/url\("?(.*?)"?\)/)[1];
      const img = new Image();
      img.src = url;
      await img.decode();
      const W = bg.clientWidth, H = bg.clientHeight;
      const k = Math.max(W / img.naturalWidth, H / img.naturalHeight); // background-size: cover
      const iw = img.naturalWidth * k, ih = img.naturalHeight * k;
      const [px, py] = getComputedStyle(bg).backgroundPosition.split(' ').map((v) => parseFloat(v) / 100);
      bg.style.backgroundSize = `${iw}px ${ih}px`;
      bg.style.backgroundPosition = `${px * (W - iw)}px ${py * (H - ih)}px`;
    });
    await page.addStyleTag({ content: BLEED_CSS });
    await page.evaluate(() => {
      document.querySelectorAll('.page').forEach((p) => {
        const safe = document.createElement('div');
        safe.className = 'safe';
        while (p.firstChild) safe.appendChild(p.firstChild);
        p.appendChild(safe);
      });
    });
    await ready(page);
    const file = path.join(OUT, 'opalzora-live-view-brochure-print.pdf');
    await page.pdf({ path: file, preferCSSPageSize: true, printBackground: true });
    execFileSync(PYTHON, ['-I', path.join(here, 'set_boxes.py'), file, String(210 + 2 * BLEED_MM), String(297 + 2 * BLEED_MM), String(BLEED_MM)], { stdio: 'inherit' });
    console.log('wrote opalzora-live-view-brochure-print.pdf (216 x 303 mm, 3 mm bleed)');
  }
} finally {
  await browser.close();
}
