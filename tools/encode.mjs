import assert from 'node:assert/strict'

// Integer frequencies totaling 4096. Keep every symbol with a nonzero count.
function frequencies(data){
  const stats=new Uint32Array(256),freq=new Uint16Array(256)
  for(let i=0;i<data.length;i++)stats[data[i]]++
  let total=0
  for(let i=0;i<256;i++)if(stats[i])total+=freq[i]=Math.max(1,Math.round(stats[i]*4096/data.length))
  while(total!==4096){
    const dir=total>4096?-1:1
    let selected=-1,best=-Infinity
    for(let j=0;j<256;j++)if(stats[j]&&freq[j]+dir>0){
      const delta=stats[j]*Math.log1p(dir/freq[j])
      if(delta>best){best=delta;selected=j}
    }
    freq[selected]+=dir
    total+=dir
  }
  return freq
}

function encode(data){
  const n=frequencies(data),cdf=new Uint16Array(256)
  // The decoder stores a frequency in twelve bits. A constant matrix can
  // stay raw instead of representing 4096 in that field.
  if(n.includes(4096))return null
  for(let i=1;i<256;i++)cdf[i]=cdf[i-1]+n[i-1]
  const states=new Uint32Array(4).fill(1<<23)
  const result=Buffer.allocUnsafe(data.length*2+528)
  let p=result.length
  for(let i=data.length-1;i>=0;i--){
    const c=data[i],f=n[c],lane=i&3
    let x=states[lane]
    while(x>=f*524288){result[--p]=x;x>>>=8}
    states[lane]=((x/f|0)<<12)+x%f+cdf[c]
  }
  p-=528
  for(let i=0;i<4;i++)result.writeUInt32LE(states[i],p+512+i*4)
  for(let i=0;i<256;i++)result.writeUInt16LE(n[i],p+i*2)
  return result.subarray(p)
}

// Quantized matrix columns have different offsets. Subtracting a byte per
// column (mod 256) gives rANS a tighter distribution without requantization.
export function center(data,width){
  assert.equal(data.length%width,0)
  assert.equal(width%4,0)
  const n=data.length/width,totals=new Uint32Array(width)
  for(let i=0;i<data.length;i+=width)
    for(let j=0;j<width;j++)totals[j]+=data[i+j]
  const bias=Buffer.from(totals.map(v=>Math.round(v/n)))
  const delta=Buffer.allocUnsafe(data.length)
  for(let i=0;i<data.length;i+=width)
    for(let j=0;j<width;j++)delta[i+j]=data[i+j]-bias[j]
  const encoded=encode(delta)
  return encoded?Buffer.concat([bias,encoded]):data
}
