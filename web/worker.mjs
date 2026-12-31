import * as ort from './ort.wasm.bundle.min.mjs'
import {tokenize,pixels} from './engine.mjs'
ort.env.wasm.numThreads=(self.crossOriginIsolated&&!location.search)?Math.min(4,Math.max(1,Math.floor((navigator.hardwareConcurrency||2)/2))):1
ort.env.wasm.wasmPaths={wasm:new URL('./ort-wasm-simd-threaded.wasm',import.meta.url).href}
async function prepare(){
  if(ort.env.wasm.numThreads===1||location.protocol==='chrome-extension:')return
  // WebView2 does not forward nested module worker requests to the local handler.
  // Load only our packaged Emscripten module, never a user-provided URL.
  const source=await (await fetch('./ort-wasm-simd-threaded.mjs')).text()
  ort.env.wasm.wasmPaths.mjs=URL.createObjectURL(new Blob([source],{type:'text/javascript'}))
}
let session,mode,vocab,ready=false
self.onmessage=async ({data})=>{
  try{
    const type=typeof data==='string'?'text':'vision'
    if(mode!==type){
      if(session) await session.release()
      session=mode=null
      const [model]=await Promise.all([fetch('./'+type+'.onnx'),ready?null:prepare()])
      ready=true
      if(!model.ok)throw Error('模型缺失')
      session=await ort.InferenceSession.create(await model.arrayBuffer(),{executionProviders:['wasm']})
      mode=type
    }
    let feeds
    if(type==='text'){
      if(!vocab) vocab=new Map((await (await fetch('./vocab.txt')).text()).split(/\r?\n/).map((word,i)=>[word,i]))
      const ids=tokenize(data,vocab)
      const tensor=values=>new ort.Tensor('int64',BigInt64Array.from(values,BigInt),[1,ids.length])
      feeds={input_ids:tensor(ids),attention_mask:tensor(ids.map(()=>1))}
    } else feeds={pixel_values:new ort.Tensor('float32',pixels(data),[1,3,224,224])}
    const vec=Object.values(await session.run(feeds))[0].data.slice()
    if(vec.length!==512||!vec.every(Number.isFinite))throw Error('特征无效')
    postMessage({vec},[vec.buffer])
  }catch(e){postMessage({error:String(e.message||e).slice(0,220)})}
}
