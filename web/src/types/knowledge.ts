import type { Pagination } from './api'

export interface KnowledgeVersion {
  documentId: number
  version: number
  title: string
  source: string
  fileName: string
  fileType: 'TEXT' | 'TXT' | 'PDF'
  fileSize: number
  originalText: string | null
  pageCount: number | null
  chunkCount: number
  chunkSize: number
  chunkOverlap: number
  analysisJson?: string | null
  parseStatus: 'PENDING' | 'PROCESSING' | 'READY' | 'FAILED'
  indexStatus: 'NOT_INDEXED' | 'PROCESSING' | 'READY' | 'FAILED'
  status: 'DRAFT' | 'PUBLISHED' | 'SUPERSEDED' | 'DISABLED'
  errorMessage: string | null
  effectiveAt: string | null
  publishedAt: string | null
  createdBy: number
  createdByUsername?: string | null
  createdAt: string
}
export interface KnowledgeDetail {
  document: { id: number; latestVersion: number; publishedVersion: number | null }
  version: KnowledgeVersion
  activeVersion: number | null
  versions: Pick<
    KnowledgeVersion,
    | 'version'
    | 'title'
    | 'fileType'
    | 'status'
    | 'parseStatus'
    | 'indexStatus'
    | 'createdBy'
    | 'createdAt'
  >[]
}
export interface KnowledgeChunk {
  id: string
  documentId: number
  version: number
  chunkIndex: number
  text: string
  pageStart: number | null
  pageEnd: number | null
  charStart: number | null
  charEnd: number | null
  metadataJson?: string | null
}

export interface KnowledgeRegion {
  page: number
  bbox: number[]
}
export interface KnowledgeLayoutBlock {
  id: string
  type: string
  title?: string
  text?: string
  ocrText?: string
  headers?: string[]
  rows?: (string | null)[][]
  rowSources?: number[]
  regions: KnowledgeRegion[]
  warnings?: string[]
  understanding?: {
    description: string
    warnings: string[]
    facts?: { label: string; value: string | number; unit: string; evidence: string }[]
    nodes?: string[]
    edges?: { from: string; to: string; condition: string }[]
  } | null
}
export interface KnowledgeAnalysis {
  warnings: string[]
  blocks: KnowledgeLayoutBlock[]
  removedNoise: { text: string; region: KnowledgeRegion; kind: string }[]
  tableGroups?: KnowledgeLayoutBlock[]
}
export interface KnowledgeList {
  documents: KnowledgeVersion[]
  pagination: Pagination
}

export const knowledgeLabels: Record<string, string> = {
  TEXT: '手工文本',
  TXT: 'TXT',
  PDF: 'PDF',
  DRAFT: '草稿',
  PUBLISHED: '已发布',
  SUPERSEDED: '历史版本',
  DISABLED: '已停用',
  PENDING: '待解析',
  PROCESSING: '处理中',
  READY: '就绪',
  FAILED: '失败',
  NOT_INDEXED: '未建索引',
}
