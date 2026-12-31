import fs from 'node:fs'
import assert from 'node:assert/strict'
import {createHash} from 'node:crypto'
import proto from 'onnx-proto'
import {center} from './encode.mjs'
import {unpack} from '../web/codec.mjs'
import {tokenize} from '../web/engine.mjs'

const model=proto.onnx.ModelProto
const sum=bytes=>createHash('sha256').update(bytes).digest('hex')
const expected={
  vision:'2a1f50fde2d121a5aa855f21741dd734e609ae274dbf9605214dd034e682597f',
  text:'6bc3b4d55fd21f359691ad60414164c025686d04827855794ea517e84157bf10'
}
const out='.work/compact'
fs.mkdirSync(out,{recursive:true})
function slim(bytes){
  const m=model.decode(bytes),g=m.graph
  const contents=fs.readFileSync('models/vocab.txt')
  assert.equal(sum(contents),'45bbac6b341c319adc98a532532882e91a9cefc0329aa57bac9ae761c27b291c')
  const vocab=contents.toString('utf8').trimEnd().split(/\r?\n/)
  const word=g.initializer.find(t=>t.name==='text_model.embeddings.word_embeddings.weight_quantized')
  const position=g.initializer.find(t=>t.name==='text_model.embeddings.position_embeddings.weight_quantized')
  assert.equal(vocab.length,21128)
  assert.deepEqual(word.dims.map(Number),[vocab.length,768])
  assert.deepEqual(g.node.filter(n=>n.input.includes(word.name)).map(n=>[n.opType,n.input[1]]),[['Gather','input_ids']])
  // The tokenizer matches a single character, a Latin run or an ASCII digit run.
  // A continuation can only arise in a multi-character run. Preserve reserved IDs.
  const keep=[],rows=[]
  for(const [id,w] of vocab.entries()){
    if(id>102&&!/^(?:[^\s]|(?:##)?(?:\p{Script=Latin}+|[0-9]+))$/u.test(w))continue
    keep.push(w)
    rows.push(word.rawData.subarray(id*768,id*768+768))
  }
  assert.deepEqual(keep.slice(100,103),['[UNK]','[CLS]','[SEP]'])
  const map=t=>new Map(t.map((v,i)=>[v,i]))
  const old=map(vocab),updated=map(keep)
  const names=(text,m,v)=>tokenize(text,m).map(id=>v[id])
  for(const text of [...vocab,'一只金色小狗 running 1234ABC','抬头望月'.repeat(24),'🌙🤖𝄞','０１２３４５６７８９','crème brûlée 上海市']){
    assert.deepEqual(names(text,old,vocab),names(text,updated,keep))
  }
  word.dims[0]=keep.length
  word.rawData=Buffer.concat(rows)
  // The position Gather uses indices 0..N-1 and N never exceeds 52.
  const ids=g.node.find(n=>n.output.includes('onnx::Slice_2171')).attribute[0].t.rawData
  for(let i=0;i<512;i++)assert.equal(ids.readBigInt64LE(i*8),BigInt(i))
  assert.deepEqual(position.dims.map(Number),[512,768])
  position.rawData=position.rawData.subarray(0,52*768)
  position.dims[0]=52
  fs.writeFileSync(out+'/vocab.txt',keep.join('\n')+'\n')
  console.log('Vocabulary',vocab.length,'->',keep.length)
  return model.encode(m).finish()
}

function pack(bytes){
  const graph=model.decode(bytes).graph
  const ranges=graph.initializer.filter(t=>t.dataType===2&&t.rawData.length>=65536)
    .map(t=>[t.rawData.byteOffset-bytes.byteOffset,t.rawData.length,Number(t.dims.at(-1))]).sort((a,b)=>a[0]-b[0])
  const parts=[],chunks=[]
  let p=0,stored=0
  function add(offset,len,width=0){
    if(!len)return
    const raw=bytes.subarray(offset,offset+len)
    let payload=width?center(raw,width):raw
    if(payload.length>=raw.length)payload=raw
    chunks.push([offset,len,stored,payload.length,payload===raw?0:width])
    parts.push(payload)
    stored+=payload.length
  }
  for(const [offset,length,width] of ranges){
    assert(offset>=p&&offset+length<=bytes.length)
    add(p,offset-p)
    for(let i=0;i<length;i+=2359296)add(offset+i,Math.min(2359296,length-i),width)
    p=offset+length
  }
  add(p,bytes.length-p)
  const index=Buffer.from(JSON.stringify(chunks))
  const header=Buffer.from([76,76,3,0,0,0,0,0,0,0,0,0])
  header.writeUInt32LE(index.length,4)
  header.writeUInt32LE(bytes.length,8)
  return Buffer.concat([header,index,...parts])
}
for(const name of ['vision','text']){
  const raw=fs.readFileSync('models/'+name+'.onnx')
  assert.equal(sum(raw),expected[name],'Unexpected encoder. Run node tools/models.cjs first.')
  const trimmed=name==='text'?slim(raw):raw
  const compressed=pack(trimmed)
  const start=performance.now()
  const result=unpack(compressed)
  console.log(name,raw.length,trimmed.length,compressed.length,Math.round(performance.now()-start)+'ms',sum(result))
  assert.equal(sum(trimmed),sum(result))
  fs.writeFileSync(out+'/'+name+'.onnx',compressed)
}
