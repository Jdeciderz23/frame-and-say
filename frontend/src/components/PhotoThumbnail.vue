<script setup lang="ts">
import { ref, watch } from 'vue'
import { readThumbnail, type AlbumPhoto } from '../api/album'

const props = defineProps<{
  eventId: string
  photo: AlbumPhoto
  token: string
  alt: string
  variant?: 'cover' | 'preview' | 'strip' | 'context'
}>()
const emit = defineEmits<{ dimensions: [width: number, height: number] }>()
const url = ref('')
const failed = ref(false)
const retry = ref(0)

watch([
  () => props.eventId, () => props.photo.photoId, () => props.photo.photoVersionId,
  () => props.photo.thumbnailAvailable, () => props.token, retry,
], async ([eventId, , , thumbnailAvailable, token], _, cleanup) => {
  const controller = new AbortController()
  let objectUrl = ''
  cleanup(() => {
    controller.abort()
    if (objectUrl) URL.revokeObjectURL(objectUrl)
  })
  url.value = ''
  failed.value = false
  if (!thumbnailAvailable) return

  try {
    const blob = await readThumbnail(eventId, props.photo, token, controller.signal)
    if (!controller.signal.aborted) {
      objectUrl = URL.createObjectURL(blob)
      url.value = objectUrl
    }
  } catch {
    if (!controller.signal.aborted) failed.value = true
  }
}, { immediate: true })
</script>

<template>
  <div class="thumbnail" :class="variant && 'thumbnail-' + variant">
    <img v-if="url && !failed" :src="url" :alt="alt"
      @load="emit('dimensions', ($event.currentTarget as HTMLImageElement).naturalWidth, ($event.currentTarget as HTMLImageElement).naturalHeight)"
      @error="failed = true" />
    <span v-else-if="variant === 'strip' || variant === 'context'" aria-hidden="true">…</span>
    <div v-else-if="failed" class="thumbnail-message">
      <p role="status">照片预览加载失败。</p>
      <button type="button" class="button retry" @click="retry++">重试缩略图</button>
    </div>
    <p v-else role="status">{{ photo.thumbnailAvailable ? '正在加载缩略图…' : '暂无缩略图' }}</p>
  </div>
</template>

<style scoped>
.thumbnail {
  display: grid;
  place-items: center;
  min-height: 110px;
  aspect-ratio: 4 / 3;
  overflow: hidden;
  border-radius: var(--radius-element);
  background: var(--color-background-muted);
  color: var(--muted);
  font-size: .875rem;
}

.thumbnail img {
  width: 100%;
  height: 100%;
  min-height: 0;
  object-fit: contain;
}

.thumbnail-cover, .thumbnail-preview, .thumbnail-strip {
  border-radius: 0;
  background: var(--photo-preview-background, var(--color-background-muted));
  color: var(--color-text-secondary);
}

.thumbnail-cover { aspect-ratio: 16 / 8; }
.thumbnail-cover img, .thumbnail-strip img { object-fit: cover; }
.thumbnail-preview {
  min-height: 0;
  aspect-ratio: var(--photo-ratio, 1.5);
}
.thumbnail-strip { min-height: 0; aspect-ratio: 4 / 3; }
.thumbnail-context { min-height: 0; aspect-ratio: 3 / 2; }
.thumbnail-message { display: grid; justify-items: center; gap: 8px; padding: 8px; }
.retry {
  background: var(--color-background-selected);
  border-color: var(--color-border-control);
  color: var(--color-text-selected);
}
.retry:hover:not(:disabled) {
  background: var(--color-action);
  border-color: var(--color-action);
  color: var(--color-on-action);
}
</style>
