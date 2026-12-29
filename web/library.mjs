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
let worker, interrupt, timer, timeout
export function stop(){
  clearTimeout(timer)
  clearTimeout(timeout)
  worker?.terminate()
  worker=null
  interrupt?.(new DOMException('已停止','AbortError'))
  interrupt=null
}
export function infer(data){
  clearTimeout(timer)
  worker??=new Worker('./worker.mjs',{type:'module'})
  return new Promise((resolve,reject)=>{
    interrupt=reject
    timeout=setTimeout(()=>{reject(Error('识别超时'));stop()},120000)
    worker.onerror=e=>{clearTimeout(timeout);reject(Error(e.message||'模型启动失败'));stop()}
    worker.onmessage=({data:{vec,error}})=>{
      clearTimeout(timeout)
      interrupt=null
      timer=setTimeout(stop,45000)
      if(error) reject(Error(error))
      else resolve(vec)
    }
    worker.postMessage(data,typeof data==='string'?[]:[data.buffer])
  })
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
export async function analyze(file,signal,stage){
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
    for(const [i,time] of times.entries()){
      signal.throwIfAborted()
      stage(video?'抽帧识别 '+(i+1)+' / '+times.length:'识别图片')
      if(video){
        source.currentTime=time
        await eventOn(source,'seeked',signal)
      }
      const ctx=scale(source,224,224)
      if(!i){
        const w=source.videoWidth||source.width,h=source.videoHeight||source.height
        const ratio=Math.min(1,360/Math.max(w,h))
        thumb=scale(source,Math.max(1,Math.round(w*ratio)),Math.max(1,Math.round(h*ratio))).canvas.toDataURL('image/jpeg',.78)
      }
      signal.throwIfAborted()
      frames.push({time,vec:await infer(ctx.getImageData(0,0,224,224).data)})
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
