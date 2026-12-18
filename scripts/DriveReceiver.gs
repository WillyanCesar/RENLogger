// Google Apps Script. Set FOLDER in Script Properties before running preparar.
function privateFolder(folder) {
  if (folder.getSharingAccess() !== DriveApp.Access.PRIVATE || folder.isTrashed())
    throw Error("Restrinja o acesso à pasta")
  return folder
}
function preparar() {
  const props = PropertiesService.getScriptProperties()
  privateFolder(DriveApp.getFolderById(props.getProperty("FOLDER")))
  const url = ScriptApp.getService().getUrl()
  if (!url || !url.endsWith("/exec")) throw Error("Implante como app da Web primeiro")
  const token = Utilities.getUuid() + Utilities.getUuid()
  props.setProperty("TOKEN", token)
  DriveApp.createFile("Convite privado RENLogger " + Date.now() + ".txt", url + "#" + token)
}
function doPost(e) {
  const reply = value => ContentService.createTextOutput(JSON.stringify(value))
    .setMimeType(ContentService.MimeType.JSON)
  const lock = LockService.getScriptLock()
  try {
    if (e.postData.length > 1500000) return reply({error:"invalid"})
    const p = JSON.parse(e.postData.contents)
    const props = PropertiesService.getScriptProperties()
    if (!p.token || p.token !== props.getProperty("TOKEN")) return reply({error:"denied"})
    const root = privateFolder(DriveApp.getFolderById(props.getProperty("FOLDER")))
    if (p.ping === true) return reply({receiver:"RENLogger-1"})
    if (!validRequest(p)) return reply({error:"invalid"})
    if (!lock.tryLock(15000)) return reply({error:"busy"})
    return reply(receive(root,props,p))
  } catch (_) {
    return reply({error:"retry"})
  } finally {
    if (lock.hasLock()) lock.releaseLock()
  }
}
function validRequest(p) {
  return typeof p.hash === "string" && /^[a-f0-9]{64}$/.test(p.hash) &&
    typeof p.vehicle === "string" && /^[a-zA-Z0-9 _-]{1,64}$/.test(p.vehicle) &&
    typeof p.session === "string" && /^[A-Za-z0-9_-]{1,36}$/.test(p.session) &&
    typeof p.date === "string" && /^20\d\d-\d\d-\d\d$/.test(p.date) &&
    Number.isSafeInteger(p.size) && p.size > 0 && p.size <= 536870912 &&
    Number.isSafeInteger(p.offset) && p.offset >= 0 && p.offset < p.size &&
    typeof p.data === "string"
}
function child(folder,name) {
  const list = folder.getFoldersByName(name)
  return privateFolder(list.hasNext() ? list.next() : folder.createFolder(name))
}
function receive(root,props,p) {
  const bytes = Utilities.base64Decode(p.data)
  if (bytes.length !== Math.min(1048576,p.size-p.offset) ||
      (!p.offset && (bytes[0] !== 80 || bytes[1] !== 75))) return {error:"invalid"}
  const key = "upload-" + p.hash
  const headers = {Authorization:"Bearer " + ScriptApp.getOAuthToken()}
  const base = "https://www.googleapis.com/"
  const filename = p.date+"_"+p.session+"_"+p.hash+".zip"
  const state = JSON.parse(props.getProperty(key) || "null")
  let url = state && state.url
  function done(file) {
    if (file.sha256Checksum !== p.hash || Number(file.size) !== p.size) return {error:"integrity"}
    props.deleteProperty(key)
    return {file:file.id,hash:file.sha256Checksum}
  }
  if (!url) {
    if (p.offset) return {error:"restart"}
    const folder = [p.vehicle,p.date.slice(0,4),p.date.slice(5,7),"Gravações"].reduce(child,root)
    const existing = folder.getFilesByName(filename)
    if (existing.hasNext()) {
      const file = existing.next()
      return done(JSON.parse(UrlFetchApp.fetch(base+"drive/v3/files/"+file.getId()+
        "?fields=id,size,sha256Checksum",{headers}).getContentText()))
    }
    const start = UrlFetchApp.fetch(base+"upload/drive/v3/files?uploadType=resumable&fields=id,size,sha256Checksum",{
      method:"post",headers:{...headers,"X-Upload-Content-Length":String(p.size),"X-Upload-Content-Type":"application/zip"},
      contentType:"application/json",payload:JSON.stringify({name:filename,parents:[folder.getId()]})
    })
    url = start.getHeaders().Location || start.getHeaders().location
    if (!url || !url.startsWith(base+"upload/")) throw Error("Drive")
    props.setProperty(key,JSON.stringify({url,created:Date.now()}))
  }
  // Query the acknowledged range after interruption, including loss of the final reply.
  function send(range,payload) {
    const r = UrlFetchApp.fetch(url,{method:"put",headers:{...headers,"Content-Range":range},
      payload,contentType:"application/zip",muteHttpExceptions:true,followRedirects:false})
    const code = r.getResponseCode()
    if (code === 200 || code === 201) return done(JSON.parse(r.getContentText()))
    if (code === 308) {
      const range = r.getHeaders().Range || r.getHeaders().range
      return {next:range ? Number(range.split("-")[1])+1 : 0}
    }
    if (code === 404 || code === 410) props.deleteProperty(key)
    return {error:"retry"}
  }
  if (state && p.offset === 0) {
    const status = send("bytes */"+p.size,[])
    if (status.next !== 0) return status
  }
  return send("bytes "+p.offset+"-"+(p.offset+bytes.length-1)+"/"+p.size,bytes)
}
