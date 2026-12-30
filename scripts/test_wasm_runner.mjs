import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import vm from 'node:vm';

// (module (memory (export "memory") 1) (func (export "add") (param i32 i32) (result i32) local.get 0 local.get 1 i32.add))
let bytes = Buffer.from('0061736d0100000001070160027f7f017f030201000503010001071002036164640000066d656d6f727902000a09010700200020016a0b','hex');
const self = {};
let response;
const fetch = async () => ({arrayBuffer: async () => bytes});
vm.runInNewContext(readFileSync('src/main/resources/wasm/runner.js','utf8'),
  {self, fetch, postMessage: data => response = data});
await self.onmessage({data:{init:true}});
assert.equal(response.memory.bytes,65536);
assert.equal(response.exports[0].name,'add');
await self.onmessage({data:{name:'add',values:'7, 5'}});
assert.match(response.message,/→  12$/);
await self.onmessage({data:{name:'add',values:'7'}});
assert.match(response.error,/Expected 2/);
assert.equal(response.retired,undefined);
// Replace i32.add with unreachable. A trap retires the instance until reset.
const valid = Buffer.from(bytes);
bytes[bytes.length - 2] = 0;
await self.onmessage({data:{init:true}});
await self.onmessage({data:{name:'add',values:'2, 1'}});
assert.equal(response.retired,true);
assert.match(response.error,/trap/);
await self.onmessage({data:{name:'add',values:'2, 1'}});
assert.match(response.error,/Reset the module/);
bytes = valid;
await self.onmessage({data:{init:true}});
await self.onmessage({data:{name:'add',values:'3, 5'}});
assert.match(response.message,/→  8$/);
bytes = Buffer.from('0061736d0100000001040160000002090103656e7601660000','hex');
await self.onmessage({data:{init:true}});
assert.match(response.error,/env.f/);
