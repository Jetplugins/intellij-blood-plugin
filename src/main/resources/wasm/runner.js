let instance;
function memory() {
  const result = {};
  for (const [key, value] of Object.entries(instance.exports)) {
    if (!(value instanceof WebAssembly.Memory)) continue;
    result.name = key;
    result.bytes = value.buffer.byteLength;
    result.hex = Array.from(new Uint8Array(value.buffer, 0, Math.min(64, result.bytes)),
      b => b.toString(16).padStart(2, '0')).join(' ');
    break;
  }
  return result;
}
self.onmessage = async ({data}) => {
  try {
    if (data.init) {
      instance = undefined;
      const module = await WebAssembly.compile(await (await fetch('module.wasm')).arrayBuffer());
      const imports = WebAssembly.Module.imports(module);
      const exports = WebAssembly.Module.exports(module);
      if (imports.length) {
        postMessage({exports, error: 'Requires host imports · ' + imports.map(x => x.module + '.' + x.name).join(', ')});
        return;
      }
      instance = await WebAssembly.instantiate(module);
      postMessage({exports, memory: memory(), message: 'Module ready'});
    } else {
      if (!instance) {
        postMessage({retired: true, error: 'Reset the module before calling another export.'});
        return;
      }
      const fn = instance.exports[data.name];
      const input = data.values.trim();
      const args = input ? input.split(/[,\s]+/).map(x => {
        if (/^-?\d+n$/.test(x)) return BigInt(x.slice(0, -1));
        if (!x || !Number.isFinite(Number(x))) throw Error('Expected numeric arguments');
        return Number(x);
      }) : [];
      if (args.length !== fn.length) throw Error('Expected ' + fn.length + ' arguments');
      const value = fn(...args);
      postMessage({memory: memory(), message: data.name + '(' + input + ')  →  ' +
        (value === undefined ? 'completed' : String(value))});
    }
  } catch (e) {
    if (e instanceof WebAssembly.RuntimeError) {
      instance = undefined;
      postMessage({retired: true, error: 'WebAssembly trap · ' + e.message + '. Reset to start a fresh instance.'});
    } else postMessage({error: e.message});
  }
};
