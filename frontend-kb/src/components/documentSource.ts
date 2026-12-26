import type { DocumentChunkSource } from '../api'

export function formatDocumentSource(source: DocumentChunkSource) {
  if (source.pageNumber) return `第 ${source.pageNumber} 页`
  if (source.sheetName && source.cellRange) return `${source.sheetName}!${source.cellRange}`
  return source.headingPath
}
