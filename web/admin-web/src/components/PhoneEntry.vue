<template>
  <button type="button" class="text-action" @click="open">手机执裁</button>
  <dialog v-if="visible" ref="dialog" @close="visible = false" aria-labelledby="phone-title" @click.self="dialog.close()">
    <section>
      <button type="button" class="close" aria-label="关闭手机执裁" autofocus @click="dialog.close()">×</button>
      <h2 id="phone-title">手机执裁</h2>
      <strong>{{ tournamentName }}</strong>
      <div>{{ divisionName }}</div>
      <img v-if="qr" width="216" height="216" :src="qr" alt="本组 H5 赛事详情二维码" />
      <p v-if="link">扫码登录，完成裁判验证后进入本组赛程。选择具体场次后再接场。</p>
      <small v-if="local && link">本地验证链接仅在本机可用</small>
      <button v-if="link" type="button" class="primary-action" @click="copy">复制链接</button>
      <input v-if="manual" readonly :value="link" aria-label="赛事链接" @focus="$event.target.select()" />
      <p role="status">{{ notice }}</p>
    </section>
  </dialog>
</template>

<script setup>
import { ref, nextTick } from 'vue'

const props = defineProps({ tournamentId: String, divisionId: String, tournamentName: String, divisionName: String })
const dialog = ref(null)
const visible = ref(false)
const qr = ref('')
const link = ref('')
const notice = ref('')
const manual = ref(false)
const local = ['localhost', '127.0.0.1'].includes(location.hostname)

async function open() {
  visible.value = true
  await nextTick()
  dialog.value?.showModal()
  manual.value = false
  notice.value = ''
  if (qr.value) return
  const production = !import.meta.env.DEV && location.origin === 'https://www.eunomia.cc'
  const origin = production ? 'https://app.eunomia.cc' : import.meta.env.VITE_H5_ORIGIN
  try {
    const url = new URL(origin)
    if (url.origin !== origin || (!production && url.hostname === 'app.eunomia.cc')
      || (local && !['localhost', '127.0.0.1'].includes(url.hostname))
      || (url.protocol !== 'https:' && !(local && url.protocol === 'http:'))) throw new Error()
    const query = new URLSearchParams({ id: props.tournamentId, divisionId: props.divisionId })
    link.value = url.origin + '/#/pages/tournament/detail?' + query
  } catch {
    notice.value = '当前环境未配置可用的 H5 地址'
    return
  }
  try {
    const { default: QRCode } = await import('qrcode')
    qr.value = await QRCode.toDataURL(link.value, { width: 432, margin: 4 })
  } catch {
    notice.value = '二维码生成失败，请复制链接'
  }
}

async function copy() {
  try {
    await navigator.clipboard.writeText(link.value)
    notice.value = '链接已复制'
  } catch {
    manual.value = true
    notice.value = '请选中链接手动复制'
  }
}
</script>

<style scoped>
dialog { padding: 0; width: min(360px,92vw); border: 1px solid var(--line); border-radius: 18px; background: var(--panel-solid); color: var(--text); }
dialog::backdrop { background: #001f1980; }
section { padding: 24px; text-align: center; overflow-wrap: anywhere; }
h2 { font-size: 20px; margin: 0 0 12px; }
.close { position: absolute; right: 10px; top: 10px; background: transparent; border: none; color: inherit; font-size: 24px; }
img, small, input { display: block; margin: 10px auto; max-width: 100%; }
p, small { color: var(--muted); font-size: 14px; }
</style>
