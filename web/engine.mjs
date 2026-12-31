export function tokenize(text, vocab) {
  const ids = [101]
  const words = text.toLowerCase().normalize('NFD').replace(/\p{M}/gu,'')
    .match(/\p{Script=Han}|\p{Script=Latin}+|[0-9]+|[^\s]/gu) || []
  for (const word of words) {
    const parts = []
    for (let start=0; start<word.length;) {
      let end=word.length, id
      while(end>start && (id=vocab.get((start?'##':'')+word.slice(start,end)))===undefined) end--
      if (id===undefined) {parts.splice(0,parts.length,100); break}
      parts.push(id)
      start=end
    }
    ids.push(...parts)
    if(ids.length>=51) break
  }
  return [...ids.slice(0,51),102]
}
const norm=[.48145466,.4578275,.40821073].map((mean,c)=>
  Float32Array.from({length:256},(_,v)=>(v/255-mean)/[.26862954,.26130258,.27577711][c]))
export function pixels(rgba){
  const n=224*224,out=new Float32Array(3*n)
  for(let c=0;c<3;c++){
    const lut=norm[c],offset=n*c
    for(let i=0;i<n;i++)out[offset+i]=lut[rgba[i*4+c]]
  }
  return out
}
export function samples(seconds){
  if(!Number.isFinite(seconds)||seconds<=0) throw Error('无法确定视频时长')
  const n=Math.min(12,Math.max(3,Math.ceil(seconds/10)))
  return Array.from({length:n},(_,i)=>seconds*(i+.5)/n)
}
export function rank(rows,query){
  return rows.map(row=>{
    let score=-Infinity, time=0
    if(query) for (const frame of row.frames) {
      let dot=0
      for(let i=0;i<query.length;i++) dot+=frame.vec[i]*query[i]
      if(dot>score){score=dot;time=frame.time}
    }
    return {row,time,score}
  }).sort((a,b)=>query?b.score-a.score:b.row.added-a.row.added)
}
