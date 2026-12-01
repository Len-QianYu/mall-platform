<template>
  <div class="chat-markdown" :class="{ 'is-streaming': streaming }" v-html="html"></div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import MarkdownIt from 'markdown-it'

const props = defineProps<{ content: string; streaming?: boolean }>()

// 原始 HTML 按文本转义，图片只显示描述，保留 Markdown 默认的链接协议校验。
const markdown = new MarkdownIt({ html: false, breaks: true })
markdown.renderer.rules.image = (tokens, index) =>
  markdown.utils.escapeHtml(tokens[index]?.content ?? '')
const html = computed(() => markdown.render(props.content))
</script>

<style scoped lang="scss">
.chat-markdown {
  min-width: 0;

  &.is-streaming :deep(> :last-child)::after {
    display: inline-block;
    width: 2px;
    height: 1em;
    margin-left: 4px;
    background-color: currentColor;
    content: '';
    vertical-align: -0.12em;
    animation: chat-cursor 0.8s step-end infinite;
  }

  :deep(p),
  :deep(ul),
  :deep(ol),
  :deep(blockquote),
  :deep(pre),
  :deep(table) {
    margin: 0 0 10px;
  }

  :deep(> :last-child) {
    margin-bottom: 0;
  }

  :deep(h1),
  :deep(h2),
  :deep(h3),
  :deep(h4),
  :deep(h5),
  :deep(h6) {
    margin: 14px 0 6px;
    font-size: 14px;
    font-weight: 600;
    line-height: 1.5;
  }

  :deep(> :first-child) {
    margin-top: 0;
  }

  :deep(ul),
  :deep(ol) {
    padding-left: 20px;
  }

  :deep(ul) {
    list-style-type: disc;
  }

  :deep(ol) {
    list-style-type: decimal;
  }

  :deep(li) {
    margin: 4px 0;
  }

  :deep(li > p) {
    margin-bottom: 4px;
  }

  :deep(strong) {
    font-weight: 600;
  }

  :deep(em) {
    font-style: italic;
  }

  :deep(a) {
    color: var(--el-color-primary);
    text-decoration: underline;
  }

  :deep(blockquote) {
    padding-left: 10px;
    border-left: 3px solid var(--el-border-color);
    color: var(--el-text-color-secondary);
  }

  :deep(code) {
    padding: 2px 4px;
    border-radius: 4px;
    background: var(--el-fill-color);
    font-size: 12px;
  }

  :deep(pre) {
    max-width: 100%;
    padding: 10px;
    overflow-x: auto;
    border-radius: 6px;
    background: var(--el-fill-color);
    white-space: pre;
  }

  :deep(pre code) {
    padding: 0;
    background: transparent;
  }

  :deep(table) {
    display: block;
    max-width: 100%;
    overflow-x: auto;
    border-collapse: collapse;
  }

  :deep(th),
  :deep(td) {
    padding: 4px 8px;
    border: 1px solid var(--el-border-color);
  }

  :deep(hr) {
    margin: 12px 0;
    border: 0;
    border-top: 1px solid var(--el-border-color);
  }
}

@keyframes chat-cursor {
  50% {
    opacity: 0;
  }
}

@media (prefers-reduced-motion: reduce) {
  .chat-markdown.is-streaming :deep(> :last-child)::after {
    animation: none;
  }
}
</style>
