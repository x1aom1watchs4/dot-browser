/*
 * Dot Engine — constrained HTML reader core for Vela.
 *
 * This is deliberately NOT a JavaScript-capable browser engine yet.
 * It parses a bounded HTML subset into a small render tree. Remote scripts,
 * iframes, plugins and active content are never executed on the watch.
 */

import dotJsRuntime from './dot-js-runtime'

const LIMITS = {
  html: 32000,
  nodes: 400,
  depth: 20,
  text: 8000,
  css: 8000
}

const VOID_TAGS = {
  area: true, base: true, br: true, col: true, embed: true,
  hr: true, img: true, input: true, link: true, meta: true,
  param: true, source: true, track: true, wbr: true
}

const DROP_TAGS = {
  script: true, iframe: true, object: true, embed: true,
  canvas: true, noscript: true, template: true
}

const ALLOWED_TAGS = {
  html: true, body: true, main: true, article: true, section: true,
  header: true, footer: true, nav: true, aside: true, div: true,
  span: true, p: true, h1: true, h2: true, h3: true, h4: true,
  h5: true, h6: true, strong: true, b: true, em: true, i: true,
  small: true, mark: true, blockquote: true, pre: true, code: true,
  ul: true, ol: true, li: true, a: true, img: true, picture: true, form: true, input: true, button: true, textarea: true, select: true, option: true, label: true,
  video: true, audio: true, source: true, br: true, hr: true,
  figure: true, figcaption: true, time: true, table: true,
  thead: true, tbody: true, tr: true, th: true, td: true
}

const BLOCK_TAGS = {
  html: true, body: true, main: true, article: true, section: true,
  header: true, footer: true, nav: true, aside: true, div: true,
  p: true, h1: true, h2: true, h3: true, h4: true, h5: true,
  h6: true, blockquote: true, pre: true, ul: true, ol: true,
  li: true, figure: true, table: true, tr: true, hr: true
}

function decodeEntities(value) {
  return String(value || '')
    .replace(/&nbsp;/gi, ' ')
    .replace(/&amp;/gi, '&')
    .replace(/&lt;/gi, '<')
    .replace(/&gt;/gi, '>')
    .replace(/&quot;/gi, '"')
    .replace(/&#39;/g, "'")
    .replace(/&#(\d+);/g, function (_, n) {
      const code = Number(n)
      return code > 0 && code <= 65535 ? String.fromCharCode(code) : ''
    })
    .replace(/&#x([0-9a-f]+);/gi, function (_, n) {
      const code = parseInt(n, 16)
      return code > 0 && code <= 65535 ? String.fromCharCode(code) : ''
    })
}

function safeUrl(value) {
  const url = decodeEntities(value).trim()
  if (!url || /^\s*(javascript|data|file|vbscript):/i.test(url)) return ''
  if (/^(https?:|\/|\.\/|\.\.\/|#)/i.test(url)) return url.slice(0, 2048)
  return ''
}

function parseAttributes(source) {
  const attrs = {}
  const re = /([^\s=/>]+)(?:\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+)))?/g
  let match
  while ((match = re.exec(source)) !== null) {
    const key = match[1].toLowerCase()
    if (key === 'onload' || key.indexOf('on') === 0 || key === 'srcdoc') continue
    attrs[key] = decodeEntities(match[2] || match[3] || match[4] || '')
  }
  return attrs
}

function parseDeclarations(source) {
  const out = {}
  String(source || '').split(';').forEach(function (part) {
    const at = part.indexOf(':')
    if (at < 1) return
    const key = part.slice(0, at).trim().toLowerCase()
    const value = part.slice(at + 1).trim()
    if (!value || /url\s*\(|expression\s*\(|javascript:/i.test(value)) return
    if (/^(color|background-color|font-size|font-weight|font-style|text-align|text-decoration|margin|margin-top|margin-bottom|padding|border-radius|display)$/.test(key)) {
      out[key] = value.slice(0, 80)
    }
  })
  return out
}

function parseStylesheet(css) {
  const rules = []
  const source = String(css || '').slice(0, LIMITS.css)
  const re = /([^{}]+)\{([^{}]*)\}/g
  let match
  while ((match = re.exec(source)) !== null && rules.length < 120) {
    const selector = match[1].trim()
    if (!/^[.#]?[a-zA-Z0-9_-]+$/.test(selector)) continue
    rules.push({ selector: selector, style: parseDeclarations(match[2]) })
  }
  return rules
}

function applyRules(node, rules) {
  const attrs = node.attrs || {}
  const classes = String(attrs.class || '').split(/\s+/)
  rules.forEach(function (rule) {
    const s = rule.selector
    if (s.charAt(0) === '.' && classes.indexOf(s.slice(1)) >= 0) {
      Object.assign(node.style, rule.style)
    } else if (s.charAt(0) === '#' && attrs.id === s.slice(1)) {
      Object.assign(node.style, rule.style)
    } else if (s === node.tag) {
      Object.assign(node.style, rule.style)
    }
  })
  Object.assign(node.style, parseDeclarations(attrs.style || ''))
}

function parse(html, extraScripts, extraCss) {
  const rawSource = String(html || '').slice(0, LIMITS.html)
  const scripts = (extraScripts || []).slice(0, dotJsRuntime.limits.scripts).map(function (code) { return String(code || '').slice(0, dotJsRuntime.limits.chars) })
  const source = rawSource.replace(/<script\b[^>]*>([\s\S]*?)<\/script\s*>/gi, function (_, code) {
    if (scripts.length < dotJsRuntime.limits.scripts) scripts.push(code.slice(0, dotJsRuntime.limits.chars))
    return ''
  })
  const root = { tag: 'root', attrs: {}, style: {}, children: [] }
  const stack = [root]
  let count = 0
  let textSize = 0
  let dropping = ''
  const styleChunks = []
  const tokens = source.match(/<!--[\s\S]*?-->|<![^>]*>|<[^>]*>|[^<]+/g) || []

  tokens.forEach(function (token) {
    if (count >= LIMITS.nodes || textSize >= LIMITS.text) return
    if (token.slice(0, 4) === '<!--' || /^<!/i.test(token)) return

    if (dropping) {
      if (dropping === 'style' && token.charAt(0) !== '<') styleChunks.push(token)
      const closeDrop = new RegExp('^<\\/\\s*' + dropping + '(?:\\s|>)', 'i')
      if (closeDrop.test(token)) dropping = ''
      return
    }

    if (/^<\//.test(token)) {
      const close = token.match(/^<\/\s*([a-z0-9:-]+)/i)
      if (!close) return
      const tag = close[1].toLowerCase()
      for (let i = stack.length - 1; i > 0; i--) {
        if (stack[i].tag === tag) {
          stack.length = i
          break
        }
      }
      return
    }

    if (token.charAt(0) !== '<') {
      const value = decodeEntities(token).replace(/\s+/g, ' ')
      if (!value.trim()) return
      const clipped = value.slice(0, LIMITS.text - textSize)
      textSize += clipped.length
      stack[stack.length - 1].children.push({ tag: '#text', text: clipped, children: [] })
      count++
      return
    }

    const open = token.match(/^<\s*([a-z0-9:-]+)([\s\S]*?)>$/i)
    if (!open) return
    const tag = open[1].toLowerCase()
    if (tag === 'embed') return
    if (DROP_TAGS[tag]) { dropping = tag; return }
    if (tag === 'style') { dropping = 'style'; return }
    if (!ALLOWED_TAGS[tag]) return

    const attrs = parseAttributes(open[2] || '')
    if (tag === 'img' || tag === 'source') attrs.src = safeUrl(attrs.src)
    if (tag === 'a') attrs.href = safeUrl(attrs.href)
    if (tag === 'video') {
      attrs.src = safeUrl(attrs.src)
      attrs.poster = safeUrl(attrs.poster)
    }

    const node = { tag: tag, attrs: attrs, style: {}, children: [] }
    stack[stack.length - 1].children.push(node)
    count++
    if (!VOID_TAGS[tag] && stack.length < LIMITS.depth) stack.push(node)
  })

  const rules = parseStylesheet(styleChunks.join('\n') + '\n' + String(extraCss || '').slice(0, LIMITS.css))
  function styleTree(node) {
    if (!node || !node.children) return
    node.children.forEach(function (child) {
      if (child.tag !== '#text') {
        applyRules(child, rules)
        styleTree(child)
      }
    })
  }
  styleTree(root)
  const scriptStats = dotJsRuntime.run(root, scripts)
  return { tree: root, scriptStats: scriptStats, stats: { nodes: count, text: textSize, truncated: source.length >= LIMITS.html } }
}

function collectText(node) {
  if (!node) return ''
  if (node.tag === '#text') return node.text || ''
  return (node.children || []).map(collectText).join(node.tag && BLOCK_TAGS[node.tag] ? ' ' : '')
}

function flatten(node, out) {
  if (!node || !node.children) return out
  node.children.forEach(function (child) {
    if (child.tag !== '#text') out.push(child)
    flatten(child, out)
  })
  return out
}

export default {
  parse: parse,
  collectText: collectText,
  flatten: flatten,
  safeUrl: safeUrl,
  parseStylesheet: parseStylesheet,
  limits: LIMITS
}
