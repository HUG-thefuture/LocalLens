import {read,write,infer,stop,prewarm,analyze,walk,frameCache} from './library.mjs'
import {rank} from './engine.mjs'
const $=id=>document.getElementById(id)
const say=msg=>$('status').textContent=msg
const clock=s=>Math.floor(s/60)+':'+String(Math.floor(s%60)).padStart(2,'0')
let rows=[],filter=0,vector,limit=48,busy,objectURL,current
const files=new Map()
const filters=[...$('filters').children].slice(0,3)
function paint(){
  $('empty').hidden=rows.length>0
  $('filters').hidden=!rows.length
  $('count').textContent=rows.length?rows.length+' 项':''
  $('title').textContent=vector?'按相似度排序':'本机图库'
  $('reset').hidden=!vector
  $('grid').replaceChildren()
  filters.forEach((b,i)=>b.setAttribute('aria-pressed',i===filter))
  const list=rank(rows.filter(r=>!filter||r.video===(filter===2)),vector)
  for(const hit of list.slice(0,limit)){
    const {row,time}=hit
    const tile=document.createElement('button'),pic=new Image(),name=document.createElement('span')
    tile.className='tile'
    tile.title=name.textContent=row.name
    pic.alt=''
    pic.loading='lazy'
    tile.append(pic,name)
    read('thumbs',row.id).then(src=>{if(src)pic.src=src}).catch(()=>say('无法读取本机缩略图'))
    if(row.video){
      const label=document.createElement('em')
      label.textContent='▶ '+(vector?'匹配 '+clock(time):clock(row.duration))
      tile.append(label)
    }
    tile.onclick=()=>preview(hit,pic.src)
    $('grid').append(tile)
  }
  if(rows.length&&!list.length)$('grid').textContent='这里还没有'+(filter===1?'图片':'视频')
  $('more').hidden=list.length<=limit
}
function reset(){
  vector=null
  limit=48
  filter=0
  $('query').value=''
  say('')
  paint()
}
function lock(active){
  for(const id of ['add','folder','start','go','clear','remove','query'])$(id).disabled=active
  $('activity').hidden=!active
  $('cancel').disabled=false
  if(active){
    busy=new AbortController()
    $('step').textContent='准备中…'
    $('activity').querySelector('progress').removeAttribute('value')
    say('')
  }else busy=null
}
$('cancel').onclick=()=>{
  busy?.abort()
  stop()
  $('cancel').disabled=true
  $('step').textContent='正在停止…'
}
async function add(items){
  if(busy)return
  lock(true)
  const pendingQuery=$('query').value.trim()
  let ok=0,skipped=0,fail=0,problem='',seen=0
  const byName=new Map()
  function remember(row){
    if(!byName.has(row.name))byName.set(row.name,[])
    byName.get(row.name).push(row)
  }
  rows.forEach(remember)
  const encode=frameCache()
  const signal=busy.signal
  try{
    for await (const item of items){
      signal.throwIfAborted()
      seen++
      const stage=text=>{
        $('step').textContent=seen+(items.length?' / '+items.length:'')+' · '+text+' · '+item.name
      }
      stage('读取文件')
      try{
        const handle=item.kind==='file'?item:null
        const file=handle?await handle.getFile():item
        const {name,lastModified,size}=file
        let previous
        for(const row of byName.get(name)||[]){

          if(handle&&row.handle?await handle.isSameEntry(row.handle):files.get(row.id)===file){previous=row;break}
        }
        if(previous&&previous.size===size&&previous.lastModified===lastModified){skipped++;continue}
        const {thumb,...result}=await analyze(file,signal,stage,encode)
        signal.throwIfAborted()
        stage('保存本机索引')
        const id=previous?.id||crypto.randomUUID()
        const row={id,name,lastModified,size,handle,added:Date.now(),...result}
        await write('put',row,thumb)
        if(!handle)files.set(id,file)
        if(previous){
          rows.splice(rows.indexOf(previous),1)
          const group=byName.get(name)
          group.splice(group.indexOf(previous),1)
        }
        remember(row)
        rows.push(row)
        ok++
        $('count').textContent=rows.length+' 项'
      }catch(e){
        if(signal.aborted)break
        fail++
        problem=item.name+'（'+e.message+'）'
        if(e.name==='QuotaExceededError'||/wasm|onnx|模型|session|backend/i.test(e.message))break
      }finally{
        if(items.length)$('activity').querySelector('progress').value=seen/items.length
      }
    }
  }catch(e){if(!signal.aborted)problem=e.message}
  finally{
    lock(false)
    reset()
    const summary=(signal.aborted?'已停止 · ':'')+'已添加 '+ok+' 项'+(skipped?' · 跳过重复 '+skipped+' 项':'')+(fail?' · 失败 '+fail+' 项':'')+(problem?' · '+problem:'')+(files.size?' · 临时打开的文件下次查看原件需重新选择。':'')
    say(summary)
    if(pendingQuery&&!signal.aborted){
      $('query').value=pendingQuery
      if(rows.length)await search(summary+' · ')
    }
  }
}
async function pick(folder){
  if(busy)return
  prewarm('vision')
  const fallback=()=>$(folder?'dir':'files').click()
  if(folder?!window.showDirectoryPicker:!window.showOpenFilePicker)return fallback()
  try{
    if(folder){
      const dir=await showDirectoryPicker()
      if(!busy)await add(walkSelection(dir))
    }else await add(await showOpenFilePicker({multiple:true,types:[{description:'图片和视频',accept:{'image/*':['.jpg','.jpeg','.png','.webp','.bmp','.gif','.avif','.jfif'],'video/*':['.mp4','.webm','.mov','.m4v','.mkv']}}]}))
  }catch(e){if(e.name!=='AbortError') fallback()}
}
async function* walkSelection(dir){yield* walk(dir,busy.signal)}
$('start').onclick=$('add').onclick=()=>pick(false)
$('folder').onclick=()=>pick(true)
for(const id of ['files','dir'])$(id).onchange=e=>{
  const list=Array.from(e.target.files).filter(f=>/^(image|video)\//.test(f.type))
  e.target.value=''
  add(list)
}
window.ondragover=e=>{e.preventDefault();document.body.classList.add('drag')}
window.ondragleave=()=>document.body.classList.remove('drag')
window.ondrop=async e=>{
  e.preventDefault()
  window.ondragleave()
  if(busy||document.querySelector('dialog[open]'))return
  const items=Array.from(e.dataTransfer.items).filter(i=>i.kind==='file')
  if(items.length)prewarm('vision')
  const list=await Promise.all(items.map(i=>{
    const file=i.getAsFile()
    return i.getAsFileSystemHandle?.().then(h=>h||file).catch(()=>file)||file
  }))
  if(list.some(i=>i?.kind==='directory'))return say('请使用「选择文件夹」添加整个目录。')
  add(list.filter(Boolean))
}
$('search').onsubmit=e=>{e.preventDefault();search()}
async function search(prefix=''){
  if(busy)return
  const q=$('query').value.trim()
  if(!q)return reset()
  if(!rows.length){say('请先添加图片或视频，再搜索画面。');return}
  lock(true)
  $('step').textContent='正在本机匹配画面…'
  try{
    const v=await infer(q)
    busy.signal.throwIfAborted()
    vector=v
    limit=48
    paint()
    say(prefix+'已按画面相似度排列。即使没有完全匹配的画面，也会显示最接近的结果。')
  }catch(e){reset();say(busy.signal.aborted?'搜索已停止':'无法搜索：'+e.message)}
  finally{lock(false)}
}
$('query').onfocus=()=>{if(rows.length&&!busy)prewarm('text')}
$('query').oninput=()=>{if(vector){vector=null;say('');paint()}}
$('tips').onclick=e=>{
  if(!busy&&e.target.tagName==='BUTTON'){$('query').value=e.target.textContent;$('search').requestSubmit()}
}
filters.forEach((btn,i)=>btn.onclick=()=>{filter=i;limit=48;paint()})
$('reset').onclick=reset
$('more').onclick=()=>{limit+=48;paint()}
$('privacy').onclick=$('manage').onclick=()=>{
  $('stats').textContent='已保存 '+rows.length+' 项 · '+rows.reduce((n,r)=>n+r.frames.length,0)+' 个画面特征'
  $('clear').disabled=!!busy||!rows.length
  $('info').showModal()
}
document.querySelectorAll('.close').forEach(b=>b.onclick=()=>b.closest('dialog').close())
$('clear').onclick=()=>$('confirm').showModal()
$('back').onclick=()=>$('confirm').close()
$('erase').onclick=async()=>{
  if(busy)return
  $('confirm').close()
  $('info').close()
  lock(true)
  try{await write('clear');rows=[];files.clear();stop();reset();say('索引已清空，原文件未改动。')}
  catch{say('清空失败，请重新打开后重试。')}
  finally{lock(false)}
}
function preview(hit,src){
  current=hit
  const pic=new Image()
  pic.src=src
  $('preview').replaceChildren(pic)
  $('detail').textContent=(hit.row.video?(vector?'封面预览 · 匹配位置 '+clock(hit.time):'封面预览 · 时长 '+clock(hit.row.duration)):'缩略图')+' · '+(hit.row.size/1048576).toFixed(2)+' MB'
  $('name').textContent=hit.row.name
  $('viewer').showModal()
}
$('viewer').onclose=()=>{
  $('preview').replaceChildren()
  if(objectURL)URL.revokeObjectURL(objectURL)
  current=objectURL=null
}
$('original').onclick=async()=>{
  const hit=current,{row,time}=hit
  try{
    let file=files.get(row.id)
    if(row.handle){
      if(row.handle.requestPermission&&await row.handle.requestPermission({mode:'read'})!=='granted')throw Error()
      file=await row.handle.getFile()
    }else if(!file){
      const picker=document.createElement('input')
      picker.type='file'
      file=await new Promise((resolve,reject)=>{picker.onchange=()=>resolve(picker.files[0]);picker.oncancel=()=>reject(Error());picker.click()})
    }
    if(current!==hit)return
    if(file.size!==row.size||file.name!==row.name||file.lastModified!==row.lastModified)throw Error()
    if(objectURL)URL.revokeObjectURL(objectURL)
    objectURL=URL.createObjectURL(file)
    const media=document.createElement(row.video?'video':'img')
    media.controls=true
    media.src=objectURL
    if(row.video)media.onloadedmetadata=()=>{media.currentTime=time}
    $('preview').replaceChildren(media)
    $('detail').textContent=row.video?'播放位置 '+clock(time):'原图'
  }catch{if(current===hit)$('detail').textContent='原件已变更或无法读取。请重新授权或重新添加。'}
}
$('remove').onclick=async()=>{
  if(busy)return
  const {row}=current
  $('viewer').close()
  lock(true)
  try{
    await write('delete',row)
    files.delete(row.id)
    rows=rows.filter(r=>r.id!==row.id)
    if(!rows.length)reset()
    else paint()
    say('已移出图库，原文件未改动。')
  }catch{say('移除失败，请重试。')}
  finally{lock(false)}
}
lock(true)
try{rows=await read('media');paint();lock(false)}
catch{say('无法访问本机数据库，请检查存储权限和剩余空间。');$('activity').hidden=true}
