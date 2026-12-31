// Byte rANS, 12-bit tables. Algorithm reference: Fabian Giesen, ryg_rans.
// Four independent states allow the engine to overlap table loads.
const SCALE=4096, LOWER=1<<23
// Chromium can deliver any number of bytes per read. Retain only the unused
// tail between requests so each worker can take ownership of its own block.
export function blocks(reader){
  let tail=new Uint8Array()
  return async length=>{
    const bytes=new Uint8Array(length)
    for(let offset=0;offset<length;){
      if(!tail.length){
        const {done,value}=await reader.read()
        if(done)throw Error('模型不完整')
        tail=value
      }
      const n=Math.min(tail.length,length-offset)
      bytes.set(tail.subarray(0,n),offset)
      tail=tail.subarray(n)
      offset+=n
    }
    if(!length&&(tail.length||!(await reader.read()).done))throw Error('模型长度异常')
    return bytes
  }
}
export function header(bytes){
  if(bytes.length<12||bytes[0]!==76||bytes[1]!==76||bytes[2]!==3||bytes[3]!==0)throw Error('模型头异常')
  const view=new DataView(bytes.buffer,bytes.byteOffset,bytes.length)
  const length=view.getUint32(4,true),size=view.getUint32(8,true)
  if(length>1048576||size>112000000||!size)throw Error('模型头异常')
  return {length,size}
}
export function index({size,length},bytes){
  if(bytes.length!==length)throw Error('模型索引不完整')
  const chunks=JSON.parse(new TextDecoder().decode(bytes))
  let next=0,end=0
  for(const [offset,count,start,len,width] of chunks){
    if(![offset,count,start,len,width].every(Number.isSafeInteger)||offset!==end||offset+count>size||
       count<=0||next!==start||len<1||len>count)throw Error('模型分段异常')
    if(width===0?len!==count:width<4||width%4||count%width||len<width+528)throw Error('模型分段长度异常')
    end=offset+count
    next+=len
  }
  if(end!==size)throw Error('模型不完整')
  return {chunks,size,stored:next}
}
export function decodePart(source,target,chunk,base,table){
  const [offset,count,start,len,width]=chunk
  let p=start+base
  if(!width){
    target.set(source.subarray(p,p+len),offset)
    return
  }
  const bias=source.subarray(p,p+width)
  p+=width
  const view=new DataView(source.buffer,source.byteOffset+p,len-width)
  let sum=0
  for(let c=0;c<256;c++){
    const n=view.getUint16(c*2,true)
    if(sum+n>SCALE||n===SCALE)throw Error('频率表异常')
    for(let i=0;i<n;i++)table[sum++]=(n<<20)|(i<<8)|c
  }
  if(sum!==SCALE||count%4)throw Error('编码异常')
  let a=view.getUint32(512,true),b=view.getUint32(516,true)
  let c=view.getUint32(520,true),d=view.getUint32(524,true)
  p+=528
  // All valid states are below 2^31. A sign bit detects the common one-byte
  // refill without branching. Very rare symbols may need a second byte.
  for(let i=offset,end=i+count;i<end;)for(let j=0;j<width;j+=4,i+=4){
    const x=table[a&4095],y=table[b&4095],z=table[c&4095],w=table[d&4095]
    target[i]=x+bias[j];target[i+1]=y+bias[j+1]
    target[i+2]=z+bias[j+2];target[i+3]=w+bias[j+3]
    a=Math.imul(a>>>12,x>>>20)+((x>>>8)&4095)
    b=Math.imul(b>>>12,y>>>20)+((y>>>8)&4095)
    c=Math.imul(c>>>12,z>>>20)+((z>>>8)&4095)
    d=Math.imul(d>>>12,w>>>20)+((w>>>8)&4095)
    const ra=(a-LOWER)>>>31,rb=(b-LOWER)>>>31,rc=(c-LOWER)>>>31,rd=(d-LOWER)>>>31
    a=(a<<(ra<<3))|(-ra&source[p]);p+=ra
    if(a<LOWER)a=(a<<8)|source[p++]
    b=(b<<(rb<<3))|(-rb&source[p]);p+=rb
    if(b<LOWER)b=(b<<8)|source[p++]
    c=(c<<(rc<<3))|(-rc&source[p]);p+=rc
    if(c<LOWER)c=(c<<8)|source[p++]
    d=(d<<(rd<<3))|(-rd&source[p]);p+=rd
    if(d<LOWER)d=(d<<8)|source[p++]
  }
  if(p!==start+base+len||a!==LOWER||b!==LOWER||c!==LOWER||d!==LOWER)throw Error('模型校验失败')
}
export function unpack(bytes){
  const h=header(bytes),base=12+h.length
  const info=index(h,bytes.subarray(12,base))
  if(base+info.stored!==bytes.length)throw Error('模型不完整')
  const out=new Uint8Array(info.size),table=new Uint32Array(SCALE)
  for(const chunk of info.chunks)decodePart(bytes,out,chunk,base,table)
  return out
}
