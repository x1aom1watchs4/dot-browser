/*
 * Dot JS runtime for Xiaomi Vela.
 *
 * Uses JS-Interpreter (Apache-2.0) + Acorn (MIT) to execute page scripts
 * as isolated ES5 programs. No host eval/Function is used. The interpreter
 * receives only the explicitly installed DOM compatibility objects.
 */
import acorn from './vendor/acorn'
import Interpreter from './vendor/js-interpreter'

Interpreter.nativeGlobal.acorn = acorn

const LIMITS = {
  scripts: 8,
  chars: 8192,
  stepsPerScript: 6000,
  totalSteps: 18000,
  nodes: 400,
  text: 8000
}

function walk(node, fn) {
  if (!node) return
  fn(node)
  ;(node.children || []).forEach(function (child) { walk(child, fn) })
}

function collectText(node) {
  if (!node) return ''
  if (node.tag === '#text') return node.text || ''
  return (node.children || []).map(collectText).join('')
}

function setText(node, value) {
  const text = String(value == null ? '' : value).slice(0, LIMITS.text)
  if (node.tag === '#text') { node.text = text; return }
  node.children = text ? [{ tag: '#text', text: text, children: [] }] : []
}

function findById(root, id) {
  let result = null
  walk(root, function (node) {
    if (!result && node.attrs && node.attrs.id === id) result = node
  })
  return result
}

function findBySelector(root, selector) {
  const s = String(selector || '').trim()
  if (!s || s.length > 80) return null
  if (s.charAt(0) === '#') return findById(root, s.slice(1))
  let result = null
  walk(root, function (node) {
    if (result || !node || node.tag === '#text') return
    const attrs = node.attrs || {}
    if (s.charAt(0) === '.') {
      if (String(attrs.class || '').split(/\s+/).indexOf(s.slice(1)) >= 0) result = node
    } else if (/^[a-z][a-z0-9-]*$/i.test(s) && node.tag === s.toLowerCase()) {
      result = node
    }
  })
  return result
}

function run(root, scripts) {
  const report = {
    engine: 'JS-Interpreter ES5',
    scripts: 0,
    steps: 0,
    executed: 0,
    errors: 0,
    budgetExceeded: false,
    unsupported: []
  }
  const list = (scripts || []).slice(0, LIMITS.scripts)
  let totalChars = 0

  list.forEach(function (source) {
    if (report.budgetExceeded) return
    const code = String(source || '')
    totalChars += code.length
    if (totalChars > LIMITS.chars) {
      report.budgetExceeded = true
      return
    }
    if (!code.trim()) return

    let interpreter
    const nodeHandles = []
    function makeNative(vm, fn) {
      return vm.createNativeFunction(fn)
    }
    function makeHandle(vm, nativeNode) {
      const existing = nodeHandles.filter(function (entry) { return entry.node === nativeNode })[0]
      if (existing) return existing.handle
      const handle = vm.createObjectProto(vm.OBJECT_PROTO)
      nodeHandles.push({ handle: handle, node: nativeNode })
      const getter = function (read) {
        return makeNative(vm, function () { return read(nativeNode) })
      }
      const setter = function (write) {
        return makeNative(vm, function (value) { write(nativeNode, value) })
      }
      vm.setProperty(handle, 'textContent', Interpreter.VALUE_IN_DESCRIPTOR, {
        get: getter(function (node) { return collectText(node) }),
        set: setter(function (node, value) { setText(node, value) }),
        enumerable: true,
        configurable: true
      })
      vm.setProperty(handle, 'innerText', Interpreter.VALUE_IN_DESCRIPTOR, {
        get: getter(function (node) { return collectText(node) }),
        set: setter(function (node, value) { setText(node, value) }),
        enumerable: true,
        configurable: true
      })
      vm.setProperty(handle, 'id', nativeNode.attrs && nativeNode.attrs.id || '')
      vm.setProperty(handle, 'className', nativeNode.attrs && nativeNode.attrs.class || '')
      vm.setProperty(handle, 'tagName', String(nativeNode.tag || '').toUpperCase())
      vm.setProperty(handle, 'getAttribute', makeNative(vm, function (name) {
        return nativeNode.attrs ? String(nativeNode.attrs[String(name)] || '') : ''
      }))
      vm.setProperty(handle, 'appendChild', makeNative(vm, function (child) {
        const entry = nodeHandles.filter(function (item) { return item.handle === child })[0]
        if (!entry || !nativeNode.children) return null
        nativeNode.children.push(entry.node)
        return child
      }))
      vm.setProperty(handle, 'removeChild', makeNative(vm, function (child) {
        const entry = nodeHandles.filter(function (item) { return item.handle === child })[0]
        if (!entry || !nativeNode.children) return null
        const index = nativeNode.children.indexOf(entry.node)
        if (index >= 0) nativeNode.children.splice(index, 1)
        return child
      }))
      vm.setProperty(handle, 'setAttribute', makeNative(vm, function (name, value) {
        if (!nativeNode.attrs) nativeNode.attrs = {}
        const key = String(name).toLowerCase()
        if (key === 'id' || key === 'class' || key === 'title' || key === 'alt') {
          nativeNode.attrs[key] = String(value).slice(0, 256)
        }
      }))
      return handle
    }

    try {
      interpreter = new Interpreter(code, function (vm, globalObject) {
        const document = vm.createObjectProto(vm.OBJECT_PROTO)
        const bodyNode = root
        vm.setProperty(document, 'getElementById', vm.createNativeFunction(function (id) {
          const node = findById(root, String(id || ''))
          return node ? makeHandle(vm, node) : null
        }))
        vm.setProperty(document, 'querySelector', vm.createNativeFunction(function (selector) {
          const node = findBySelector(root, selector)
          return node ? makeHandle(vm, node) : null
        }))
        vm.setProperty(document, 'createTextNode', vm.createNativeFunction(function (value) {
          return makeHandle(vm, { tag: '#text', text: String(value || '').slice(0, LIMITS.text), children: [] })
        }))
        vm.setProperty(document, 'createElement', vm.createNativeFunction(function (tag) {
          const name = String(tag || 'div').toLowerCase()
          if (!/^[a-z][a-z0-9-]{0,20}$/.test(name)) return null
          return makeHandle(vm, { tag: name, attrs: {}, style: {}, children: [] })
        }))
        vm.setProperty(document, 'body', makeHandle(vm, bodyNode))
        vm.setProperty(document, 'documentElement', makeHandle(vm, root))
        vm.setProperty(document, 'title', Interpreter.VALUE_IN_DESCRIPTOR, {
          get: vm.createNativeFunction(function () { return root.title || '' }),
          set: vm.createNativeFunction(function (value) { root.title = String(value).slice(0, 120) }),
          configurable: true,
          enumerable: true
        })
        vm.setProperty(globalObject, 'document', document)
        vm.setProperty(globalObject, 'window', globalObject)
        vm.setProperty(globalObject, 'self', globalObject)
        const consoleObject = vm.createObjectProto(vm.OBJECT_PROTO)
        vm.setProperty(consoleObject, 'log', vm.createNativeFunction(function () {}))
        vm.setProperty(consoleObject, 'warn', vm.createNativeFunction(function () {}))
        vm.setProperty(consoleObject, 'error', vm.createNativeFunction(function () {}))
        vm.setProperty(globalObject, 'console', consoleObject)
      })
      // Do not use the interpreter's worker-based RegExp timeout: Vela apps
      // do not expose Web Workers. Reject regexp literals rather than risk a
      // catastrophic native regexp blocking the watch.
      interpreter.REGEXP_MODE = 0
      let scriptSteps = 0
      while (scriptSteps < LIMITS.stepsPerScript &&
             report.steps < LIMITS.totalSteps &&
             interpreter.step()) {
        scriptSteps++
        report.steps++
      }
      if (interpreter.stateStack.length && scriptSteps >= LIMITS.stepsPerScript) {
        report.budgetExceeded = true
      }
      if (report.steps >= LIMITS.totalSteps) report.budgetExceeded = true
      report.scripts++
      report.executed++
      root.title = root.title || ''
    } catch (error) {
      report.scripts++
      report.errors++
      report.unsupported.push(String(error && error.message || 'Script error').slice(0, 100))
    }
  })
  return report
}

export default { run: run, limits: LIMITS }
