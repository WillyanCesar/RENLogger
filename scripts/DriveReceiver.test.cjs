const assert = require('node:assert/strict')
const vm = require('node:vm')
const fs = require('node:fs')
const crypto = require('node:crypto')
const bytes = Buffer.alloc(1048600,1)
bytes.write('PK')
const hash = crypto.createHash('sha256').update(bytes).digest('hex')
const store = new Map([['FOLDER','root'],['TOKEN','test']])
const props = {
  getProperty:k=>store.get(k),
  setProperty:(k,v)=>store.set(k,v),
  deleteProperty:k=>store.delete(k)
}
let shared = true, finished = false, uploads = 0
const folder = {
  getSharingAccess:()=>shared?'public':'private', isTrashed:()=>false,
  getFoldersByName:()=>({hasNext:()=>false}), createFolder:()=>folder,
  getFilesByName:()=>({hasNext:()=>finished,next:()=>folder}), getId:()=> 'private-folder'
}
const api = {
  ContentService:{MimeType:{JSON:'json'},createTextOutput:s=>({setMimeType:()=>JSON.parse(s)})},
  LockService:{getScriptLock:()=>({hasLock:()=>true,tryLock:()=>true,releaseLock(){}})},
  DriveApp:{Access:{PRIVATE:'private'},getFolderById:()=>folder},
  ScriptApp:{getOAuthToken:()=> 'test'},
  PropertiesService:{getScriptProperties:()=>props},
  Utilities:{base64Decode:s=>Buffer.from(s,'base64')},
  UrlFetchApp:{fetch:(url,opts)=>{
    const meta = {getResponseCode:()=>200,getContentText:()=>JSON.stringify({
      id:'fileIdentifier',sha256Checksum:hash,size:bytes.length})}
    if (!opts.method) return meta
    if (opts.method === 'post') return {getHeaders:()=>({Location:'https://www.googleapis.com/upload/mock'})}
    if (opts.payload.length) uploads++
    if (opts.headers['Content-Range'].startsWith('bytes 1048576-')) {
      finished = true
      return meta
    }
    return {getResponseCode:()=>308,getHeaders:()=>({Range:'bytes=0-1048575'})}
  }}
}
vm.runInNewContext(fs.readFileSync(__dirname+'/DriveReceiver.gs','utf8'),api)
function post(overrides={}) {
  const contents = JSON.stringify({token:'test',hash,size:bytes.length,offset:0,vehicle:'Sandero-01',
    date:'2026-12-18',session:'abcd',data:bytes.subarray(0,1048576).toString('base64'),...overrides})
  return api.doPost({postData:{contents,length:contents.length}})
}
assert.equal(post({token:'bad'}).error,'denied')
assert.equal(post({ping:true}).error,'retry')
shared=false
assert.equal(post({ping:true}).receiver,'RENLogger-1')
assert.equal(post({vehicle:'../escape'}).error,'invalid')
assert.equal(post({data:'YQ=='}).error,'invalid')
assert.equal(post().next,1048576)
assert.equal(post().next,1048576)
assert.equal(uploads,1)
assert.equal(post({offset:1048576,data:bytes.subarray(1048576).toString('base64')}).hash,hash)
assert.equal(post().file,'fileIdentifier')
assert.equal(uploads,2)
assert.equal(post({hash:'0'.repeat(64)}).error,'integrity')
console.log('OK – authentication, privacy, inputs, resume, deduplication and integrity')

