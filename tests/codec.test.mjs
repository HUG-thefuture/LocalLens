import test from 'node:test'
import assert from 'node:assert/strict'
import {blocks,header,index,unpack,decodePart} from '../web/codec.mjs'
import {center} from '../tools/encode.mjs'

function fixture(chunks=[[0,2,0,2,0],[2,2,2,2,0]]){
  const info=Buffer.from(JSON.stringify(chunks))
  const prefix=Buffer.from([76,76,3,0,0,0,0,0,4,0,0,0])
  prefix.writeUInt32LE(info.length,4)
  return Buffer.concat([prefix,info,Buffer.from([0,128,254,255])])
}
test('header, offsets and raw blocks respect a byte view',()=>{
  const data=Buffer.concat([Buffer.alloc(7),fixture()]).subarray(7)
  const h=header(data)
  assert.equal(index(h,data.subarray(12,12+h.length)).stored,4)
  assert.deepEqual([...unpack(data)],[0,128,254,255])
})
test('reject truncated models, unsupported headers, gaps, overlaps and impossible lengths',()=>{
  const data=fixture()
  assert.throws(()=>unpack(data.subarray(0,11)))
  assert.throws(()=>unpack(data.subarray(0,-1)))
  assert.throws(()=>unpack(Buffer.concat([data,Buffer.alloc(1)])))
  for(const bad of [[1,3,0,3,0],[0,4,1,4,0],[0,4,0,4,4],[0,4,0,1,0],[0,5,0,5,0]]){
    assert.throws(()=>unpack(fixture([bad])))
  }
  assert.throws(()=>unpack(fixture([[0,2,0,2,0],[1,2,2,2,0]])))
  data[2]++
  assert.throws(()=>unpack(data))
  data[2]--
  data.writeUInt32LE(0xffffffff,8)
  assert.throws(()=>unpack(data))
})
test('stream reader handles an index split across arbitrary boundaries',async()=>{
  const data=fixture()
  for(const stride of [1,5,12,17,24,100]){
    const stream=new ReadableStream({
      start(ctrl){
        for(let i=0;i<data.length;i+=stride)ctrl.enqueue(data.subarray(i,i+stride))
        ctrl.close()
      }
    })
    const read=blocks(stream.getReader())
    const h=header(await read(12))
    const info=index(h,await read(h.length))
    assert.deepEqual([...await read(info.stored)],[0,128,254,255])
    await read(0)
    await assert.rejects(read(1))
  }
})
test('stream reader checks for trailing data',async()=>{
  const read=blocks(new Blob([Uint8Array.of(1,2)]).stream().getReader())
  await read(1)
  await assert.rejects(read(0))
})
test('four rANS states restore offsets, wrap-around and rare symbols',()=>{
  const width=768
  const data=Buffer.from(Array.from({length:width*96},(_,i)=>
    (i%8191===0?197:0)+i%width+Math.floor(i/width)%11))
  const coded=center(data,width)
  assert.ok(coded.length<data.length)
  const out=Buffer.alloc(data.length+5)
  const table=new Uint32Array(4096)
  const decode=()=>decodePart(coded,out,[5,data.length,17,coded.length,width],-17,table)
  decode()
  assert.deepEqual(out.subarray(5),data)
  coded.fill(0,width,width+512)
  assert.throws(decode)
  const constant=Buffer.alloc(width*2,123)
  assert.equal(center(constant,width),constant)
})
