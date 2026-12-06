export interface ToolSwitch {
  name: string
  label: string
  description: string
  enabled: boolean
  effectiveEnabled: boolean
}

export interface ToolControlConfig {
  enabled: boolean
  tools: ToolSwitch[]
}

export interface ToolControlUpdate {
  enabled?: boolean
  tools?: Record<string, boolean>
}

export interface ToolFlowNodeData {
  title: string
  subtitle: string
  description: string
  icon: string
  tone: 'blue' | 'purple' | 'orange' | 'green'
  target?: 'left' | 'top'
  source?: 'right' | 'bottom'
  control?: { key: string; label: string; enabled: boolean; effectiveEnabled: boolean }
  tools?: ToolSwitch[]
}
