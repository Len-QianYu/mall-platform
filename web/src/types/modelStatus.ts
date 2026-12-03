export interface ModelProviderStatus {
  id: 'deepseek' | 'modelscope'
  label: string
  model: string
  configured: boolean
  state: 'unconfigured' | 'disabled' | 'untested' | 'available' | 'unavailable'
  failureCode: string | null
  lastAttemptAt: string | null
  lastSuccessAt: string | null
  lastFailureAt: string | null
  lastLatencyMs: number | null
  attempts: number
  successes: number
  failures: number
}

export interface ModelStatus {
  preferredProvider: string
  preferredModel: string
  activeProvider: string
  activeModel: string
  lastUsedProvider: string | null
  fallbackReason: string | null
  retryAt: string | null
  probing: boolean
  fallbackUses: number
  startedAt: string
  providers: ModelProviderStatus[]
  recentSwitches: { from: string; to: string; reason: string; at: string }[]
}

export const modelStateLabels: Record<string, string> = {
  unconfigured: '未配置',
  disabled: '未启用',
  untested: '尚未调用',
  available: '最近调用成功',
  unavailable: '最近调用失败',
}
export const modelFailureLabels: Record<string, string> = {
  NOT_CONFIGURED: '首选模型未配置或未启用',
  PRIMARY_DISABLED: '首选模型未启用',
  INSUFFICIENT_BALANCE: '余额不足或尚未充值',
  RATE_LIMITED: '模型服务限流',
  AUTH_FAILED: '模型凭据无效或无权限',
  TIMEOUT: '模型调用超时',
  INVALID_RESPONSE: '模型回复未完成',
  PROVIDER_UNAVAILABLE: '模型服务暂不可用',
}
