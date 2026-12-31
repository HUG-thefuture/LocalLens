import {samples} from './engine.mjs'
export const db = new Promise((resolve,reject)=>{
  const request=indexedDB.open('locallens-v1',1)
  request.onupgradeneeded=()=>{
    for (const store of ['media','thumbs']) request.result.createObjectStore(store)
  }
  request.onerror=()=>reject(request.error)
  request.onsuccess=()=>resolve(request.result)
})
export async function read(table,key){
  const store=(await db).transaction(table).objectStore(table)
  const req=key===undefined?store.getAll():store.get(key)
  return new Promise((resolve,reject)=>{
    req.onerror=()=>reject(req.error)
    req.onsuccess=()=>resolve(req.result)
  })
}
export async function write(action,row,thumb){
  const tx=(await db).transaction(['media','thumbs'],'readwrite')
  const done=new Promise((resolve,reject)=>{
    tx.onabort=()=>reject(tx.error)
    tx.oncomplete=resolve
  })
  try{
    for(const name of ['media','thumbs']){
      const store=tx.objectStore(name)
      if(action==='put')store.put(name==='media'?row:thumb,row.id)
      else if(action==='delete')store.delete(row.id)
      else if(action==='clear')store.clear()
      else throw Error('无效操作')
    }
  }catch(e){tx.abort();await done.catch(()=>{});throw e}
  return done
}
let worker, interrupt, timer, timeout, preparing, loaded
export function stop(){
  clearTimeout(timer)
  clearTimeout(timeout)
  worker?.terminate()
  worker=preparing=loaded=null
  interrupt?.(new DOMException('已停止','AbortError'))
  interrupt=null
}
// Inference is serial. Retry only a failed threaded session in a fresh worker.
let single=false
async function run(data,threaded){
  clearTimeout(timer)
  worker??=new Worker(threaded?'./worker.mjs':'./worker.mjs?single',{type:'module'})
  const active=worker
  return new Promise((resolve,reject)=>{
    interrupt=reject
    const fail=msg=>{
      if(worker!==active)return
      reject(Error(msg))
      stop()
    }
    timeout=setTimeout(()=>fail('识别超时'),threaded?30000:120000)
    active.onerror=e=>fail(e.message||'模型启动失败')
    active.onmessage=({data:{vec,error}})=>{
      if(worker!==active)return
      if(error)return fail(error)
      clearTimeout(timeout)
      interrupt=null
      timer=setTimeout(stop,45000)
      loaded=data.warm||(typeof data==='string'?'text':'vision')
      resolve(vec)
    }
    // Keep the 224px input available if the machine needs a single-thread retry.
    active.postMessage(data)
  })
}
// Start loading at the user's first action. A file picker or typing can hide this
// latency, and an idle page never allocates a model on its own.
export function prewarm(type){
  if(preparing||interrupt||loaded===type)return
  const job={type}
  preparing=job
  job.done=run({warm:type},crossOriginIsolated&&!single).catch(e=>{
    if(e.name==='AbortError')throw e
    single=true
  }).finally(()=>{if(preparing===job)preparing=null})
  job.done.catch(()=>{})
}
export async function infer(data){
  if(preparing){
    if(preparing.type===(typeof data==='string'?'text':'vision'))await preparing.done
    else stop()
  }
  if(!crossOriginIsolated||single)return run(data,false)
  try{return await run(data,true)}
  catch(e){
    if(e.name==='AbortError')throw e
    single=true
    return run(data,false)
  }
}

// Reuse only identical normalized inputs. No persistent fingerprints.
export function frameCache(){
  const recent=new Map()
  return async (rgba,signal)=>{
    const key=new Uint8Array(await crypto.subtle.digest('SHA-256',rgba)).join('.')
    signal.throwIfAborted()
    if(recent.has(key))return recent.get(key)
    const vec=await infer(rgba)
    if(recent.size>=2048)recent.delete(recent.keys().next().value)
    recent.set(key,vec)
    return vec
  }
}
function eventOn(element,event,signal){
  return new Promise((resolve,reject)=>{
    const done=error=>{
      clearTimeout(timeout)
      element.removeEventListener(event,ready)
      element.removeEventListener('error',fail)
      signal.removeEventListener('abort',abort)
      if(error)reject(error)
      else resolve()
    }
    const timeout=setTimeout(()=>done(Error('读取超时')),20000)
    const ready=()=>done(),fail=()=>done(Error('无法解码视频')),abort=()=>done(signal.reason)
    signal.addEventListener('abort',abort)
    element.addEventListener(event,ready)
    element.addEventListener('error',fail)
  })
}
function scale(source,w,h){
  const canvas=document.createElement('canvas')
  canvas.width=w
  canvas.height=h
  const ctx=canvas.getContext('2d')
  ctx.imageSmoothingQuality='high'
  ctx.drawImage(source,0,0,w,h)
  return ctx
}
export async function analyze(file,signal,stage,encode=frameCache()){
  const video=file.type.startsWith('video/')||/\.(mp4|mov|m4v|webm|mkv)$/i.test(file.name)
  const frames=[]
  let source,url,thumb,duration=0
  try{
    if(video){
      source=document.createElement('video')
      source.muted=true
      source.preload='auto'
      url=URL.createObjectURL(file)
      source.src=url
      await eventOn(source,'loadeddata',signal)
      // WebM recordings can omit duration until the decoder seeks to the end.
      if(source.duration===Infinity){
        source.currentTime=1e8
        await eventOn(source,'seeked',signal)
      }
      duration=source.duration
    }else{
      if(!/\.(jpe?g|png|webp|bmp|gif|avif|heic|heif|jfif)$/i.test(file.name))throw Error('不支持的图片格式')
      source=await createImageBitmap(file)
    }
    const times=video?samples(duration):[0]
    // Never seek until the current frame has been copied out of the decoder.
    function seek(time){
      const event=eventOn(source,'seeked',signal)
      source.currentTime=time
      return event
    }
    if(video)await seek(times[0])
    for(const [i,time] of times.entries()){
      signal.throwIfAborted()
      stage(video?'抽帧识别 '+(i+1)+' / '+times.length:'识别图片')

      const ctx=scale(source,224,224)
      if(!i){
        const w=source.videoWidth||source.width,h=source.videoHeight||source.height
        const ratio=Math.min(1,360/Math.max(w,h))
        thumb=scale(source,Math.max(1,Math.round(w*ratio)),Math.max(1,Math.round(h*ratio))).canvas.toDataURL('image/jpeg',.78)
      }
      signal.throwIfAborted()
      const pixels=ctx.getImageData(0,0,224,224).data
      const pending=encode(pixels,signal)
      if(video&&i+1<times.length){
        // Settle both tasks before the next file can reuse the inference worker.
        const [prediction,decoded]=await Promise.allSettled([pending,seek(times[i+1])])
        if(prediction.status==='rejected')throw prediction.reason
        if(decoded.status==='rejected')throw decoded.reason
        frames.push({time,vec:prediction.value})
      }else frames.push({time,vec:await pending})
    }
    return {frames,thumb,video,duration}
  }finally{
    if(url){source.removeAttribute('src');source.load();URL.revokeObjectURL(url)}
    else source?.close()
  }
}
export async function* walk(handle,signal){
  for await (const child of handle.values()){
    signal.throwIfAborted()
    if(child.kind==='directory')yield* walk(child,signal)
    else if(/\.(jpe?g|png|webp|bmp|gif|avif|heic|heif|jfif|mp4|mov|webm|m4v|mkv)$/i.test(child.name))yield child
  }
}
