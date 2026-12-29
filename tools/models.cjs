// Keep the upstream graph's ordering, constants and normalization.
const {onnx} = require('onnx-proto')
const fs = require('node:fs'), crypto = require('node:crypto')
const {execFileSync} = require('node:child_process')
fs.mkdirSync('models',{recursive:true})
fs.mkdirSync('.work',{recursive:true})
function source(name, path, sha){
  if(!fs.existsSync(path)) execFileSync('curl.exe',['-fLSs','--retry','3','https://huggingface.co/Xenova/chinese-clip-vit-base-patch16/resolve/f26904860903e70e050b8f48255e5f48401816e9/'+name,'-o',path])
  const data=fs.readFileSync(path)
  if(crypto.createHash('sha256').update(data).digest('hex')!==sha) throw Error('Invalid SHA256: '+path)
  return data
}
source('vocab.txt','models/vocab.txt','45bbac6b341c319adc98a532532882e91a9cefc0329aa57bac9ae761c27b291c')
const model = onnx.ModelProto.decode(source('onnx/model_quantized.onnx','.work/model.onnx','a2c2849329eafb24100acec5a9421a39f8cb445296444c5c98855b69e5e7a751'))
const g=model.graph
for(const [name,target] of [['vision','image_embeds'],['text','text_embeds']]){
  const names=new Set([target])
  const node=g.node.slice().reverse().filter(n=>{
    if(!n.output.some(s=>names.has(s)))return false
    for(const s of n.input)if(s)names.add(s)
    return true
  }).reverse()
  const graph={...g,name,node,output:g.output.filter(x=>x.name===target)}
  for(const k of ['input','initializer','valueInfo'])graph[k]=g[k].filter(x=>names.has(x.name))
  console.log(name,graph.input.map(x=>x.name),JSON.stringify(graph.output))
  if(!graph.output.length||graph.input.length!==(name==='vision'?1:2))throw Error('Unexpected model')
  fs.writeFileSync('models/'+name+'.onnx',onnx.ModelProto.encode({...model,graph}).finish())
}
