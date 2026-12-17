<script setup lang="ts">
import WorkspaceIcon from '../components/WorkspaceIcon.vue'
import coast from '../assets/album-coast.webp'

const steps = [
  { icon: 'photo', name: '一起选', detail: '打开同一本相册，给你看过的照片打分。' },
  { icon: 'members', name: '分别授权', detail: '出镜者可以分别决定照片能否群内分享和公开发布。' },
  { icon: 'layers', name: '公平推荐', detail: '从符合分享条件的照片中，找出兼顾成员偏好的组合。' },
] as const
</script>

<template>
  <div class="page-width home">
    <section class="home-hero" aria-labelledby="home-heading">
      <div class="hero-copy">
        <h1 id="home-heading">一起选出想分享的照片</h1>
        <p>在同一本相册里看图、评价和确认分享，再生成适合本次用途的推荐组合。</p>
        <div class="form-actions">
          <RouterLink to="/events" class="button primary">我的活动 <WorkspaceIcon name="right" /></RouterLink>
          <RouterLink to="/album" class="button">打开相册</RouterLink>
        </div>
      </div>
      <figure class="home-photo">
        <img :src="coast" alt="沿着海岸步道前行的徒步者" width="1099" height="733" fetchpriority="high" />
      </figure>
    </section>
    <section class="home-steps" aria-label="选片流程">
      <article v-for="step in steps" :key="step.name">
        <WorkspaceIcon :name="step.icon" />
        <h2>{{ step.name }}</h2>
        <p>{{ step.detail }}</p>
      </article>
    </section>
  </div>
</template>

<style scoped>
.home { display: grid; gap: var(--spacing-6); }
.home-hero {
  display: grid;
  grid-template-columns: minmax(0, 4fr) minmax(0, 5fr);
  align-items: center;
  gap: clamp(20px, 5vw, 56px);
  padding: clamp(20px, 4vw, 40px);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-container);
  background: var(--color-background-surface);
}
.hero-copy { display: grid; gap: var(--spacing-5); }
.hero-copy h1 { font-size: clamp(1.875rem, 4vw, 3.375rem); line-height: 1.16; text-wrap: balance; }
.hero-copy p, .home-steps p { color: var(--color-text-secondary); line-height: 1.65; }
.home-photo { margin: 0; padding: var(--spacing-2); border-radius: var(--radius-element); background: var(--color-background-card); box-shadow: var(--shadow-low); }
.home-photo img { display: block; width: 100%; height: auto; border-radius: 4px; }
.home-steps { display: grid; grid-template-columns: repeat(3, 1fr); gap: var(--spacing-4); }
.home-steps article { display: grid; gap: var(--spacing-2); align-content: start; padding: var(--spacing-4); border-block-start: 1px solid var(--color-border-control); }
.home-steps svg { color: var(--color-accent); }
.home-steps h2 { font-size: 1rem; }
.home-steps p { font-size: .875rem; }
@media (max-width: 700px) {
  .home-hero, .home-steps { grid-template-columns: minmax(0, 1fr); }
  .home-steps { gap: 0; }
}
</style>
