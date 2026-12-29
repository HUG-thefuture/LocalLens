chrome.action.onClicked.addListener(async()=>{
  const url=chrome.runtime.getURL('index.html')
  const [tab]=await chrome.runtime.getContexts({contextTypes:['TAB'],documentUrls:[url]})
  if(tab){
    try{
      await chrome.windows.update(tab.windowId,{focused:true})
      await chrome.tabs.update(tab.tabId,{active:true})
      return
    }catch{/* The original tab was closed during activation. */}
  }
  await chrome.tabs.create({url})
})
