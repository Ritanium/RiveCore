// Read the component tag types used in these system messages, including their click and hover actions.
export function message(bytes) {
  let pos=0
  function string() {
    const length=bytes.readUInt16BE(pos)
    pos+=2
    const text=bytes.toString('utf8',pos,pos+length)
    pos+=length
    return text
  }
  function value(tag) {
    switch (tag) {
      case 1: return bytes[pos++]
      case 3: pos+=4;return bytes.readInt32BE(pos-4)
      case 8: return string()
      case 9: {
        const type=bytes[pos++],size=value(3)
        return Array.from({length:size},()=>value(type))
      }
      case 10: {
        const fields=Object.create(null)
        for (let t=bytes[pos++];t!==0;t=bytes[pos++]) fields[string()]=value(t)
        return fields
      }
      default: throw Error('Unexpected component tag '+tag)
    }
  }
  return value(bytes[pos++])
}
export function parts(node,style={}) {
  if (typeof node==='string') return [{...style,text:node}]
  if (Array.isArray(node)) return node.flatMap(n=>parts(n,style))
  if (Object.hasOwn(node,'')) return parts(node[''],style)
  const {extra,text,...props}=node
  const current={...style,...props}
  return [...(text?[{...current,text}]:[]),...parts(extra??[],current)]
}
