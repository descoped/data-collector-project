// Measures pages of dc's documentation site as a reader sees them. Paste it into a page of the site (the browser's
// JavaScript tool, Playwright's evaluate, or the console) while `pnpm dev` serves it, then call:
//
//   await measurePages(['user/concepts', 'user/configuration'], [1280, 390])
//   await measurePages(['user/concepts'], [390], '.prose td:first-child { white-space: nowrap }')
//                                 (the third argument: CSS that has not landed yet)
//
// Each page is loaded into a hidden iframe of each width. For each it gives the words of the article, the tables, how
// many left-column cells wrap onto a second line (the standard wants none), whether the page scrolls sideways outside
// a code block, a table or a figure (it must not), the figures, and the code blocks. Pass page paths under /docs/,
// without slashes at the ends. With no pages it measures every page the sidebar links to.
async function measurePages(pages, widths = [1280, 390], extraCss = '') {
  if (!pages || pages.length === 0) {
    pages = [...new Set([...document.querySelectorAll('nav a[href^="/docs/"]')]
      .map((a) => a.getAttribute('href').replace(/^\/docs\/|\/$/g, ''))
      .filter(Boolean))]
  }
  const rows = []
  for (const page of pages) {
    // a page by its slug under /docs/ ('' is the docs home), or a whole path that starts with /
    const path = page.startsWith('/') ? page : page ? `/docs/${page}/` : '/docs/'
    const html = await fetch(path).then((r) => r.text())
    for (const width of widths) {
      const frame = document.createElement('iframe')
      Object.assign(frame.style, { width: `${width}px`, height: '900px', position: 'absolute', left: '-10000px' })
      document.body.appendChild(frame)
      frame.srcdoc = html
      await new Promise((done) => { frame.onload = done })
      await new Promise((done) => setTimeout(done, 300))
      const doc = frame.contentDocument
      if (extraCss) {
        const style = doc.createElement('style')
        style.textContent = extraCss
        doc.head.appendChild(style)
        await new Promise((done) => setTimeout(done, 100))
      }
      const article = doc.querySelector('article') || doc.body
      let cells = 0
      let wrapped = 0
      const wrappedKeys = []
      for (const row of article.querySelectorAll('table tbody tr')) {
        const cell = row.cells[0]
        if (!cell) continue
        cells++
        const range = doc.createRange()
        range.selectNodeContents(cell)
        const lineHeight = parseFloat(getComputedStyle(cell).lineHeight) || 24
        if (range.getBoundingClientRect().height > lineHeight * 1.6) {
          wrapped++
          if (wrappedKeys.length < 5) wrappedKeys.push(cell.textContent.trim().slice(0, 40))
        }
      }
      // sideways scrolling: an element wider than the article, outside a code block, a table or a figure (each of
      // those scrolls in its own box on a phone)
      const limit = article.getBoundingClientRect().right + 1
      const overflowing = [...article.querySelectorAll('*')]
        .filter((el) => !el.closest('pre, table, .diagram') && el.getBoundingClientRect().right > limit)
        .slice(0, 3)
        .map((el) => el.tagName.toLowerCase() + (el.className ? `.${String(el.className).split(' ')[0]}` : ''))
      rows.push({
        page,
        width,
        words: (article.innerText || '').split(/\s+/).filter(Boolean).length,
        tables: article.querySelectorAll('table').length,
        leftColumnWrapped: `${wrapped}/${cells}`,
        wrappedKeys,
        sideways: overflowing,
        figures: article.querySelectorAll('figure.diagram, pre.mermaid').length,
        codeBlocks: article.querySelectorAll('pre:not(.mermaid)').length,
      })
      frame.remove()
    }
  }
  return rows
}
