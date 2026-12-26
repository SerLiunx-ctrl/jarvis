type Upload = {id: number; name:string; state:string; completed:number; total:number}
let nextId = 0
let generation = 0
let recent: Upload[] = []
const subscribers = new Set<() => void>()
export const readUploads = () => recent
export function subscribeUploads(listener: () => void) {
  subscribers.add(listener)
  return () => {subscribers.delete(listener)}
}
export function clearUploads() { generation++; recent=[]; subscribers.forEach(f=>f()) }
export function startUpload(name:string, total:number) {
  const id=++nextId
  const session = generation
  function update(state:string,completed:number) {
    if (session !== generation) return
    recent=[{id,name,state,completed,total},...recent.filter(r=>r.id!==id)].slice(0,100)
    subscribers.forEach(f=>f())
  }
  update('上传中',0)
  return update
}
