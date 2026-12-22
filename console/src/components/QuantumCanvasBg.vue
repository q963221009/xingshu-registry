<template>
  <canvas ref="canvasRef" class="quantum-canvas" aria-hidden="true" />
</template>

<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue'

const props = withDefaults(defineProps<{ density?: number; interactive?: boolean }>(), {
  density: 68,
  interactive: true,
})

const canvasRef = ref<HTMLCanvasElement | null>(null)
let rafId = 0
let resizeHandler: (() => void) | null = null
let moveHandler: ((e: MouseEvent) => void) | null = null

interface StarNode {
  x: number
  y: number
  vx: number
  vy: number
  r: number
  hue: string
  alpha: number
  phase: number
}

onMounted(() => {
  const canvas = canvasRef.value
  if (!canvas) return
  const ctx = canvas.getContext('2d')
  if (!ctx) return

  const reduced = window.matchMedia?.('(prefers-reduced-motion: reduce)').matches
  const palette = ['#60a5fa', '#2dd4bf', '#818cf8', '#38bdf8']
  const mouse = { x: -9999, y: -9999 }
  let w = 0
  let h = 0
  let dpr = 1
  let nodes: StarNode[] = []

  const initNodes = () => {
    dpr = Math.min(window.devicePixelRatio || 1, 2)
    w = canvas.clientWidth || window.innerWidth
    h = canvas.clientHeight || window.innerHeight
    canvas.width = Math.floor(w * dpr)
    canvas.height = Math.floor(h * dpr)
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0)

    const count = Math.max(28, Math.min(props.density, Math.floor((w * h) / 22000)))
    nodes = Array.from({ length: count }, (_, i) => ({
      x: Math.random() * w,
      y: Math.random() * h,
      vx: (Math.random() - 0.5) * 0.36,
      vy: (Math.random() - 0.5) * 0.36,
      r: 1.4 + Math.random() * 1.9,
      hue: palette[i % palette.length],
      alpha: 0.45 + Math.random() * 0.45,
      phase: Math.random() * Math.PI * 2,
    }))
  }

  const drawFrame = (t: number) => {
    ctx.clearRect(0, 0, w, h)

    // 柔焦星云极光底色层
    const g1 = ctx.createRadialGradient(w * 0.22, h * 0.24, 0, w * 0.22, h * 0.24, w * 0.55)
    g1.addColorStop(0, 'rgba(43, 69, 197, 0.30)')
    g1.addColorStop(1, 'rgba(7, 11, 20, 0)')
    ctx.fillStyle = g1
    ctx.fillRect(0, 0, w, h)

    const g2 = ctx.createRadialGradient(w * 0.78, h * 0.76, 0, w * 0.78, h * 0.76, w * 0.5)
    g2.addColorStop(0, 'rgba(15, 118, 110, 0.26)')
    g2.addColorStop(1, 'rgba(7, 11, 20, 0)')
    ctx.fillStyle = g2
    ctx.fillRect(0, 0, w, h)

    // 更新节点位置
    for (const n of nodes) {
      if (!reduced) {
        n.x += n.vx
        n.y += n.vy
        if (n.x < -20) n.x = w + 20
        if (n.x > w + 20) n.x = -20
        if (n.y < -20) n.y = h + 20
        if (n.y > h + 20) n.y = -20
      }
    }

    // 节点间星轨连线
    const maxDist = 148
    for (let i = 0; i < nodes.length; i++) {
      const a = nodes[i]
      for (let j = i + 1; j < nodes.length; j++) {
        const b = nodes[j]
        const dx = a.x - b.x
        const dy = a.y - b.y
        const dist = Math.hypot(dx, dy)
        if (dist < maxDist) {
          const opacity = (1 - dist / maxDist) * 0.24
          ctx.strokeStyle = `rgba(125, 174, 255, ${opacity.toFixed(3)})`
          ctx.lineWidth = 0.85
          ctx.beginPath()
          ctx.moveTo(a.x, a.y)
          ctx.lineTo(b.x, b.y)
          ctx.stroke()
        }
      }
      // 鼠标交互引力丝
      if (props.interactive) {
        const md = Math.hypot(a.x - mouse.x, a.y - mouse.y)
        if (md < 180) {
          const op = (1 - md / 180) * 0.46
          ctx.strokeStyle = `rgba(45, 212, 191, ${op.toFixed(3)})`
          ctx.lineWidth = 1.1
          ctx.beginPath()
          ctx.moveTo(a.x, a.y)
          ctx.lineTo(mouse.x, mouse.y)
          ctx.stroke()
        }
      }
    }

    // 绘制发光星点
    for (const n of nodes) {
      const pulse = reduced ? 1 : 0.72 + 0.28 * Math.sin(t * 0.0018 + n.phase)
      ctx.globalAlpha = n.alpha * pulse
      ctx.fillStyle = n.hue
      ctx.beginPath()
      ctx.arc(n.x, n.y, n.r, 0, Math.PI * 2)
      ctx.fill()
    }
    ctx.globalAlpha = 1

    if (!reduced) {
      rafId = requestAnimationFrame(drawFrame)
    }
  }

  initNodes()
  rafId = requestAnimationFrame(drawFrame)

  resizeHandler = () => initNodes()
  window.addEventListener('resize', resizeHandler)
  if (props.interactive) {
    moveHandler = (e: MouseEvent) => {
      const rect = canvas.getBoundingClientRect()
      mouse.x = e.clientX - rect.left
      mouse.y = e.clientY - rect.top
    }
    window.addEventListener('mousemove', moveHandler, { passive: true })
  }
})

onBeforeUnmount(() => {
  if (rafId) cancelAnimationFrame(rafId)
  if (resizeHandler) window.removeEventListener('resize', resizeHandler)
  if (moveHandler) window.removeEventListener('mousemove', moveHandler)
})
</script>

<style scoped>
.quantum-canvas {
  position: absolute;
  inset: 0;
  width: 100%;
  height: 100%;
  display: block;
  pointer-events: none;
}
</style>
