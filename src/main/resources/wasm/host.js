document.body.innerHTML = `
<style>
:root {color-scheme:__THEME__;--bg:__PANEL__;--surface:__FIELD__;--fg:__TEXT__;--border:__BORDER__}
body {font:13px/1.45 system-ui; background:var(--bg); color:var(--fg); margin:12px}
h2 {font-size:13px;margin:15px 0 6px}
form {display:flex;gap:10px;flex-wrap:wrap;align-items:end}
label {display:grid;gap:6px;flex:1 1 145px;min-width:0}
button,input,select {font:inherit;padding:5px 10px;background:var(--surface);color:var(--fg);border:1px solid var(--border);border-radius:5px;min-width:0}
button:enabled {cursor:pointer}
button.call:enabled {background:#3574d4;border-color:#3574d4;color:white}
pre {border:1px solid var(--border);border-radius:6px;padding:9px 12px;margin:0;background:var(--surface);
font:12px/1.55 monospace;white-space:pre-wrap;overflow-wrap:anywhere;max-height:32vh;overflow:auto}
small {display:block;margin-top:6px;color:color-mix(in srgb,var(--fg) 82%,transparent)}
button:disabled,input:disabled,select:disabled {opacity:.65}
@media (max-height:440px) { body{margin:6px 12px} h2{margin:6px 0 3px} pre{padding:4px 9px;line-height:1.4} }
@media (max-width:480px) { label{flex-basis:120px} }
</style>
<form><label>Export<select id="names" disabled></select></label>
<label>Arguments<input id="args" disabled placeholder="e.g. 12, 4"></label>
<button class="call" disabled>Call</button><button type="button" id="reset">Reset</button></form>
<small>Separate numbers with commas. Append n for 64-bit integers.</small>
<h2>Console</h2><pre tabindex="0" role="log" id="log"></pre>
<h2>Memory</h2><pre tabindex="0" id="memory"></pre>
<h2>Module exports</h2><pre tabindex="0" id="exports"></pre>`;
const el = id => document.getElementById(id);
const call = document.querySelector('.call');
let worker, timeout;
function log(text) {
  el('log').textContent = (el('log').textContent + text + '\n').slice(-16000);
  el('log').scrollTop = el('log').scrollHeight;
}
function enable(on) { call.disabled = el('names').disabled = el('args').disabled = !on; }
function send(data) {
  enable(false);
  timeout = setTimeout(() => {
    worker.terminate();
    log('Execution stopped after 5 seconds. Reset to restart.');
  },5000);
  worker.postMessage(data);
}
function reset() {
  clearTimeout(timeout);
  worker?.terminate();
  el('names').replaceChildren();
  el('args').value = '';
  el('log').textContent = '';
  el('exports').textContent = 'Reading module…';
  el('memory').textContent = 'Unavailable';
  log('Loading local module…');
  worker = new Worker('runner.js');
  worker.onerror = e => { clearTimeout(timeout); log(e.message || 'Worker unavailable'); };
  worker.onmessage = ({data}) => {
    clearTimeout(timeout);
    if (data.exports) {
      el('exports').textContent = data.exports.map(x => x.kind.padEnd(10) + x.name).join('\n') || 'No exports';
      if (!data.error) for (const x of data.exports)
        if (x.kind === 'function') el('names').add(new Option(x.name,x.name));
    } else if (!el('names').length) el('exports').textContent = 'Unavailable';
    if (data.memory) {
      const m = data.memory;
      el('memory').textContent = m.bytes === undefined ? 'No exported memory' :
        m.bytes.toLocaleString() + ' bytes  ·  First 64 bytes\n' +
        (m.hex.match(/.{1,48}/g) || []).join('\n');
    }
    if (data.exports) el('log').textContent = '';
    log(data.error || data.message);
    if (data.retired) {
      worker.terminate();
      el('memory').textContent = 'Instance retired';
      el('reset').focus();
    }
    enable(!data.retired && el('names').length > 0);
    document.title = data.error ? 'Module error' : 'Module ready';
  };
  send({init:true});
}
document.querySelector('form').onsubmit = e => {
  e.preventDefault();
  if (!call.disabled) send({name:el('names').value,values:el('args').value});
};
el('reset').onclick = reset;
reset();
