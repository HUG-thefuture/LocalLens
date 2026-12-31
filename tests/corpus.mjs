// Use the same fixture on both versions. Hash raw Float32 bytes, including
// token combinations that can change IDs when the vocabulary is remapped.
const log=m=>window.chrome.webview.postMessage(String(m))
try{
  const {infer,stop}=await import('./library.mjs')
  const texts=[
    '   ','星星🌈🌙','狗'.repeat(49),'猫'.repeat(50),'山'.repeat(99),
    'A café in São Paulo','CRÈME brûlée','ａｂＣ１２３','𝄞🎻','商品 7928716',
    '足球##比赛','C++ / 北京 2026-12-31','[CLS] [SEP] [MASK]','富士山の桜',
    'αβγ Привет мир','中文 Running 1234abc 生日🎂'
  ]
  for(const scene of ['草地上','夜晚的海边','落雪的窗外','地铁站里','阳光下','过年时']){
    for(const subject of ['有人骑车','踢球的孩子','金色小狗','无人机飞过','红灯笼','一辆蓝色汽车','花朵随风摇摆','咖啡杯和雨伞']){
      texts.push(scene+subject)
    }
  }
  const vectors=new Float32Array(texts.length*512)
  for(const [i,text] of texts.entries()){
    const v=await infer(text)
    if(v.length!==512||!v.every(Number.isFinite))throw Error('Invalid vector '+i)
    vectors.set(v,i*512)
  }
  const sha=await crypto.subtle.digest('SHA-256',vectors)
  log(texts.length+' vectors '+[...new Uint8Array(sha)].map(n=>n.toString(16).padStart(2,'0')).join(''))
  stop()
  log('PASS')
}catch(e){log('FAIL '+e.message+' '+e.stack)}
