const log=m=>window.chrome.webview.postMessage(String(m))
const check=(ok,reason)=>{if(!ok)throw Error(reason)}
try{
  const {analyze,infer,read,write,stop,prewarm}=await import('./library.mjs')
  const {rank}=await import('./engine.mjs')
  const signal=new AbortController().signal
  log('Local WebView2 · file picker '+typeof window.showOpenFilePicker)
  if(location.search){
    const rows=await read('media')
    check(rows.length===3,'index reload')
    prewarm('vision')
    stop()
    prewarm('text')
    for(const [text,id] of [['大红灯笼',0],['足球比赛',1],['红色的灯笼',0],['足球运动员',1]]){
      const start=performance.now(),v=await infer(text)
      const scores=rank(rows.slice(0,2),v)
      log(text+' '+scores.map(h=>h.row.id+'='+h.score.toFixed(3))+' '+Math.round(performance.now()-start)+'ms')
      check(scores[0].row.id===id,'ranking')
      const t=rank([rows[2]],v)[0].time
      log('video '+t)
      check(id===0?t<rows[2].frames[2].time:t===rows[2].frames[2].time,'video seek')
    }
    await write('delete',rows[0])
    check(!await read('thumbs',0),'thumbnail removal')
    await write('clear')
    check(!(await read('media')).length&&!(await read('thumbs')).length,'clear')
    stop()
    await import('./app.mjs')
    const $=id=>document.getElementById(id)
    const delay=ms=>new Promise(r=>setTimeout(r,ms))
    const wait=async()=>{
      for(let i=0;i<600;i++){
        await delay(50)
        if(!$('add').disabled)return
      }
      throw Error('app timeout')
    }
    await wait()
    await delay(300)
    log('EMPTY')
    await delay(350)
    const dt=new DataTransfer()
    for(const path of ['festival.jpg','football-match.jpg']){
      dt.items.add(new File([await (await fetch(path)).blob()],path,{type:'image/jpeg'}))
    }
    $('files').files=dt.files
    $('files').dispatchEvent(new Event('change'))
    await wait()
    check($('grid').children.length===2,'app import '+$('status').textContent)
    $('query').focus()
    $('query').value='足球比赛'
    $('search').requestSubmit()
    await wait()
    check($('grid').firstElementChild.title==='football-match.jpg','app order')
    await delay(200)
    log('RESULT')
    await delay(350)
    $('grid').firstElementChild.click()
    $('original').click()
    await delay(250)
    check($('preview').firstElementChild.naturalWidth>0,'file preview')
    $('remove').click()
    await wait()
    check($('grid').children.length===1,'remove')
    $('manage').click()
    $('clear').click()
    $('erase').click()
    await wait()
    check(!(await read('media')).length,'erase')
    stop()
    log('PASS')
  }else{
    await write('clear')
    prewarm('vision')
    const pictures=[]
    for(const path of ['festival.jpg','football-match.jpg']){
      const file=new File([await (await fetch(path)).blob()],path,{type:'image/jpeg'})
      const t=performance.now()
      const {thumb,frames}=await analyze(file,signal,log)
      log('image '+Math.round(performance.now()-t)+' ms')
      check(Math.abs(Math.hypot(...frames[0].vec)-1)<.01,'normalization')
      await write('put',{id:pictures.length,frames},thumb)
      pictures.push(await createImageBitmap(file))
    }
    const canvas=document.createElement('canvas')
    canvas.width=480
    canvas.height=360
    const stream=canvas.captureStream(10)
    const rec=new MediaRecorder(stream,{mimeType:'video/webm;codecs=vp8'})
    const recorded=new Promise(resolve=>rec.ondataavailable=e=>resolve(e.data))
    rec.start()
    for(let i=0;i<30;i++){
      canvas.getContext('2d').drawImage(pictures[i<20?0:1],0,0,480,360)
      await new Promise(r=>setTimeout(r,100))
    }
    rec.stop()
    const file=new File([await recorded],'test.webm',{type:'video/webm'})
    log('video '+file.size)
    stream.getTracks().forEach(track=>track.stop())
    const {thumb,frames}=await analyze(file,signal,log)
    check(frames.length===3,'video frames')
    await write('put',{id:2,frames},thumb)
    stop()
    location.replace('test.html?reload')
  }
}catch(e){log('FAIL '+e.message+' '+e.stack)}
