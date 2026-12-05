<script setup lang="ts">
import { ref, watch } from 'vue'
import { readThumbnail, type AlbumPhoto } from '../api/album'

const props = defineProps<{
  eventId: string
  photo: AlbumPhoto
  token: string
  alt: string
  variant?: 'cover' | 'preview' | 'strip'
}>()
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
    <img v-if="url && !failed" :src="url" :alt="alt" @error="failed = true" />
    <span v-else-if="variant === 'strip'" aria-hidden="true">…</span>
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
  border-radius: 7px;
  background: #e8eddc;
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
  background: var(--photo-preview-background, #11161c);
  color: var(--muted, #e8e0d6);
}

.thumbnail-cover { aspect-ratio: 16 / 8; }
.thumbnail-cover img, .thumbnail-strip img { object-fit: cover; }
.thumbnail-preview {
  aspect-ratio: auto;
  height: var(--viewer-preview-height, clamp(220px, 45svh, 420px));
}
.thumbnail-strip { min-height: 0; aspect-ratio: 4 / 3; }
.thumbnail-message { display: grid; justify-items: center; gap: 8px; padding: 8px; }
.retry { background: #fcfcf9; color: var(--accent); }
</style>
