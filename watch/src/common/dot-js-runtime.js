/*
 * Dot JS compatibility runtime for Xiaomi Vela.
 *
 * A deliberately small, budgeted interpreter for safe, literal DOM updates.
 * It does NOT use eval/Function and is NOT a general ECMAScript engine.
 * Unsupported statements are ignored; page HTML remains available.
 */
const BUDGET = { scripts: 8, chars: 4096, operations: 32, value: 512 }

function literal(source) {
  const s = String(source || '').trim()
  if (s.length > BUDGET.value) return null
  if ((s.charAt(0) === "'" && s.charAt(s.length - 1) === "'") ||
      (s.charAt(0) === '"' && s.charAt(s.length - 1) === '"')) {
    return s.slice(1, -1).replace(/\\n/g, '\n').replace(/\\t/g, '\t')
      .replace(/\\(['"\\])/g, '$1')
  }
  if (s === 'true') return 'true'
  if (s === 'false') return 'false'
  if (/^\d+(?:\.\d+)?$/.test(s)) return s
  return null
}

function walk(node, fn) {
  if (!node) return
  fn(node)
  ;(node.children || []).forEach(function (child) { walk(child, fn) })
}

function setText(node, value) {
  node.children = [{ tag: '#text', text: String(value).slice(0, BUDGET.value), children: [] }]
}

function findById(root, id) {
  let found = null
  walk(root, function (node) {
    if (!found && node.attrs && node.attrs.id === id) found = node
  })
  return found
}

function run(root, scripts) {
  let chars = 0
  let operations = 0
  const report = { scripts: 0, operations: 0, skipped: 0, budgetExceeded: false }
  ;(scripts || []).slice(0, BUDGET.scripts).forEach(function (code) {
    if (report.budgetExceeded) return
    chars += code.length
    if (chars > BUDGET.chars) {
      report.budgetExceeded = true
      return
    }
    report.scripts++
    // Supported subset: literal text assignments to an element selected by id,
    // plus document.title and document.body.textContent.
    const re = /document\.(?:getElementById\((['"])([A-Za-z0-9_:-]{1,64})\1\)|title|body\.textContent)\s*(?:\.textContent|\.innerText)?\s*=\s*(['"])([\s\S]*?)\3\s*;?/g
    let match
    while ((match = re.exec(code)) !== null) {
      if (++operations > BUDGET.operations) {
        report.budgetExceeded = true
        break
      }
      const targetExpr = match[0].slice(0, match[0].indexOf('=')).trim()
      const value = literal(match[3] + match[4] + match[3])
      if (value === null) { report.skipped++; continue }
      let target = null
      if (targetExpr === 'document.title') {
        root.title = value
        report.operations++
        continue
      }
      if (targetExpr === 'document.body.textContent' || targetExpr === 'document.body.innerText') {
        target = root
      } else {
        const idMatch = targetExpr.match(/getElementById\(['"]([A-Za-z0-9_:-]{1,64})['"]\)/)
        if (idMatch) target = findById(root, idMatch[1])
      }
      if (target) {
        setText(target, value)
        report.operations++
      } else {
        report.skipped++
      }
    }
    // Any non-empty script with no supported statement is explicitly counted.
    if (code.trim() && !/document\./.test(code)) report.skipped++
  })
  report.operations = Math.min(operations, BUDGET.operations)
  return report
}

export default { run: run, limits: BUDGET }
