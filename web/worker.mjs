import * as ort from './ort.wasm.bundle.min.mjs'
import {tokenize,pixels} from './engine.mjs'
import {header,index,blocks,unpack} from './codec.mjs'
const desktop=location.origin==='https://locallens.invalid'
const root=desktop?'https://models.locallens.invalid/':new URL('./',import.meta.url).href
const threads=(self.crossOriginIsolated&&!location.search)?Math.min(8,Math.max(1,Math.floor((navigator.hardwareConcurrency||2)/2))):1
ort.env.wasm.numThreads=threads
ort.env.wasm.wasmPaths={wasm:root+'ort-wasm-simd-threaded.wasm'}

async function text(file){
  const response=await fetch('./'+file)
  if(!response.ok)throw Error('本地组件缺失')
  return response.text()
}
const localModule=source=>URL.createObjectURL(new Blob([source],{type:'text/javascript'}))
let decoderURL
async function prepare(){
  if(threads===1)return
  decoderURL=new URL('./decode.mjs',import.meta.url)
  if(!desktop)return
  // WebView2 does not forward nested worker requests. Only use known bundled modules.
  const [runtime,codec,decode]=await Promise.all(['ort-wasm-simd-threaded.mjs','codec.mjs','decode.mjs'].map(text))
  ort.env.wasm.wasmPaths.mjs=localModule(runtime)
  decoderURL=localModule(codec+'\n'+decode.substring(decode.indexOf('\n')))
}

async function load(response){
  if(threads===1||typeof SharedArrayBuffer==='undefined'||!response.body)
    return unpack(new Uint8Array(await response.arrayBuffer()))
  const reader=response.body.getReader(),read=blocks(reader)
  const h=header(await read(12))
  const info=index(h,await read(h.length))
  const dest=new Uint8Array(new SharedArrayBuffer(info.size))
  const pool=[]
  try{
    const tasks=Array.from({length:threads},()=>{
      const worker=new Worker(decoderURL,{type:'module'})
      pool.push(worker)
      return new Promise((resolve,reject)=>{
        worker.onmessage=resolve
        worker.onerror=reject
      })
    })
    // Feed the pool as soon as one block arrives, overlapping I/O and decoding.
    async function distribute(){
      let next=0,first=0
      while(first<info.chunks.length){
        let end=first+1
        while(end<info.chunks.length&&info.chunks[end][0]-info.chunks[first][0]<2097152)end++
        const chunks=info.chunks.slice(first,end)
        const start=chunks[0][2],last=chunks.at(-1)
        const source=await read(last[2]+last[3]-start)
        pool[next++%threads].postMessage({source,dest,chunks,base:-start},[source.buffer])
        first=end
      }
      await read(0)
      for(const worker of pool)worker.postMessage(null)
    }
    await Promise.all([...tasks,distribute()])
    return dest
  }finally{
    pool.forEach(w=>w.terminate())
    await reader.cancel()
  }
}
// Initialize WASM while the large file is being read and decoded. ONNX Runtime
// has no separate init call, so use a 69-byte opset-17 Identity(x) -> y graph.
const options={executionProviders:['wasm']}
async function bootstrap(){
  const identity='CAg6OgoQCgF4EgF5IghJZGVudGl0eRIEaW5pdFoPCgF4EgoKCAgBEgQKAggBYg8KAXkSCgoICAESBAoCCAFCAhAR'
  const probe=await ort.InferenceSession.create(Uint8Array.from(atob(identity),c=>c.charCodeAt(0)),options)
  await probe.release()
}
async function model(type){
  const res=await fetch(root+type+'.onnx')
  if(!res.ok)throw Error('模型缺失')
  return load(res)
}
let session,mode,vocab,ready
async function init(type){
  if(mode===type)return
  if(session)await session.release()
  session=mode=null
  if(!ready){
    await prepare()
    ready=bootstrap()
  }
  const [bytes]=await Promise.all([model(type),ready])
  session=await ort.InferenceSession.create(bytes,options)
  mode=type
}
let queue=Promise.resolve()
self.onmessage=({data})=>{
  queue=queue.then(async()=>{
    const type=data.warm||(typeof data==='string'?'text':'vision')
    await init(type)
    if(data.warm){postMessage({warm:true});return}
    let feeds
    if(type==='text'){
      if(!vocab)vocab=new Map((await text('vocab.txt')).split(/\r?\n/).map((word,i)=>[word,i]))
      const ids=tokenize(data,vocab)
      const tensor=values=>new ort.Tensor('int64',BigInt64Array.from(values,BigInt),[1,ids.length])
      feeds={input_ids:tensor(ids),attention_mask:tensor(ids.map(()=>1))}
    }else feeds={pixel_values:new ort.Tensor('float32',pixels(data),[1,3,224,224])}
    const vec=Object.values(await session.run(feeds))[0].data.slice()
    if(vec.length!==512||!vec.every(Number.isFinite))throw Error('特征无效')
    postMessage({vec},[vec.buffer])
  }).catch(e=>postMessage({error:String(e.message||e).slice(0,220)}))
}
