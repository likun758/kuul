---
name: site-loop
description: Change the kuul website (site/) through a loop that keeps Chinese and English in sync and checks the result in a real browser, not just the build. Use for any edit to site/ pages, the home page, styles, diagrams, or when a design doc in docs/init/ changes and the site must follow.
---

# Site loop

The website is VitePress in `site/`: Chinese at the root, English under `/en/`, the same file names on both sides. Its conventions are in CLAUDE.md under "项目官网（site/）". The loop's reasoning is in `docs/loop/LoopEngineering.md` §3.2.

## 1. Change both languages together

- Every edit to `site/docs/X.md` has a matching edit to `site/en/docs/X.md`, and the other way round. Home page copy lives in `Home.vue` as `t('中文', 'English')`.
- If the change starts from `docs/init/`, update the site page from the design doc, never the reverse.
- A diagram used on a Chinese page needs an English copy in `site/public/images/en/` with the same file name. English pages link `/images/en/...`.
- Mark features that don't exist yet with `<Badge type="info" text="设计目标" />` / `design target`. Switch to `可用` / `available` only when the code ships.
- Visual style: light first, generous spacing, no boxes that fence content in; colours come from the `--kuul-*` tokens in `custom.css`.

## 2. Verify (the build is not enough)

1. `scripts/verify.sh --fast`: zh/en page parity and English diagrams.
2. `cd site && npm run docs:build`: compile and dead links.
3. **Look at it in the browser.** Start the `site` preview (port 5173, `/kuul/`), and for each page you touched check:
   - light and dark theme;
   - Chinese and English;
   - mobile width (375px): no horizontal scroll (`document.documentElement.scrollWidth <= innerWidth`);
   - anything interactive (hover, scroll-reveal, animation) by actually hovering and scrolling;
   - translated SVGs: no text running out of its box.

   If the browser pane is hidden, screenshots fail. Show the pane first. After scrolling, wait a moment before taking a screenshot.

Hover, animation and overflow bugs only show up in step 3. A green build alone does not make the change done.

## 3. Close

Report what changed on each side and what you checked, then name anything not checked. Do not commit unless the user asks. On `main`, `.github/workflows/site.yml` deploys to GitHub Pages.
