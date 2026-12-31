// Fixed, local-only fixtures. Run identical inputs in each build.
const log=m=>window.chrome.webview.postMessage(String(m))
try {
  const {analyze,infer,prewarm,stop}=await import('./library.mjs')
  const signal=new AbortController().signal
  const files=await Promise.all(['festival.jpg','football-match.jpg','flower.webm'].map(async path=>{
    const blob=await (await fetch(path)).blob()
    return new File([blob],path,{type:path.endsWith('jpg')?'image/jpeg':'video/webm'})
  }))
  const digests=[]
  const digest=async vec=>{
    const bytes=await crypto.subtle.digest('SHA-256',vec)
    digests.push([...new Uint8Array(bytes)].map(x=>x.toString(16).padStart(2,'0')).join(''))
  }
  const run=async file=>{
    const start=performance.now()
    const {frames}=await analyze(file,signal,()=>{})
    const elapsed=performance.now()-start
    for(const f of frames)await digest(f.vec)
    return Math.round(elapsed)
  }
  const result={isolated:crossOriginIsolated,cores:navigator.hardwareConcurrency,cold:await run(files[0]),photos:[],videos:[],query:[]}
  for(let i=0;i<6;i++)result.photos.push(await run(files[i%2]))
  for(let i=0;i<3;i++)result.videos.push(await run(files[2]))
  for(const text of ['红色灯笼','一场球赛','花朵在风中摇摆','街边的小猫','人们坐在桌子边喝茶']){
    const t=performance.now(),v=await infer(text)
    result.query.push(Math.round(performance.now()-t))
    await digest(v)
  }
  stop()
  // Measure the visible wait separately. Use a fresh worker for both builds.
  // Keep the 21 original digests unchanged so older baselines still compare.
  if(document.documentElement.hasAttribute('data-picker')){
    const pause=()=>new Promise(resolve=>setTimeout(resolve,1500))
    prewarm?.('vision')
    await pause()
    result.picked=await run(files[0])
    if(digests.pop()!==digests[0])throw Error('prewarmed image mismatch')
    prewarm?.('text')
    await pause()
    const start=performance.now(),v=await infer('红色灯笼')
    result.submitted=Math.round(performance.now()-start)
    await digest(v)
    if(digests.pop()!==digests[16])throw Error('prewarmed query mismatch')
    stop()
  }
  log(JSON.stringify(result))
  log(digests.join(' '))
  log('PASS')
}catch(e){log('FAIL '+e.message+' '+e.stack)}
