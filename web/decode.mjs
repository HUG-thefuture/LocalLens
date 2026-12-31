import {decodePart} from './codec.mjs'
// A decoder sees only a slice of the bundled model and writes disjoint ranges.
const table=new Uint32Array(4096)
self.onmessage=({data})=>{
  if(!data){postMessage(true);return}
  const {source,dest,chunks,base}=data
  for(const part of chunks)decodePart(source,dest,part,base,table)
}
