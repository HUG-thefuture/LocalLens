import test from 'node:test'
import assert from 'node:assert/strict'
import {samples,rank,tokenize,pixels} from '../web/engine.mjs'
test('sample centers and bounds',()=>{
  assert.deepEqual(samples(3),[.5,1.5,2.5])
  assert.equal(samples(31).length,4)
  assert.equal(samples(3600).length,12)
  for(const n of [Infinity,NaN,0,-1])assert.throws(()=>samples(n))
})
test('query uses best frame, not video cover',()=>{
  const rows=[{frames:[{vec:[1,0],time:0},{vec:[0,1],time:8}]},{frames:[{vec:[.8,.6],time:0}]}]
  assert.equal(rank(rows,[0,1])[0].time,8)
  assert.equal(rank(rows,[1,0])[0].time,0)
})
test('WordPiece, unknown characters and context bound',()=>{
  const v=new Map([['猫',3],['run',4],['##ning',5]])
  assert.deepEqual(tokenize('猫 Running 狗',v),[101,3,4,5,100,102])
  assert.equal(tokenize('猫'.repeat(99),v).length,52)
})
test('channel order and normalization',()=>{
  const rgba=new Uint8Array(224*224*4)
  rgba[0]=255
  const x=pixels(rgba)
  assert.equal(x.length,224*224*3)
  assert.ok(x[0]>1.92&&x[224*224]<-1.74&&x[2*224*224]<-1.47)
})
test('pixel lookup preserves the previous float32 inputs for every channel value',()=>{
  const n=224*224
  const rgba=Uint8ClampedArray.from({length:n*4},(_,i)=>(i>>2)+i%4)
  const out=pixels(rgba)
  for(let c=0;c<3;c++)for(let i=0;i<256;i++){
    const x=rgba[4*i+c]/255
    assert.equal(out[c*n+i],Math.fround((x-[.48145466,.4578275,.40821073][c])/[.26862954,.26130258,.27577711][c]))
  }
})
