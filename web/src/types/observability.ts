export interface ObservabilityConfig {
  tracingEnabled: boolean
  prechangeEvaluationEnabled: boolean
}
export type ObservabilityUpdate = Partial<ObservabilityConfig>
