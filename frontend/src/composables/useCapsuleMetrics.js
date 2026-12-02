/**
 * 读取右上角胶囊安全区。
 *
 * 横屏页面的胶囊坐标按横屏宽度返回，而 getSystemInfoSync 在部分基础库/开发者工具里
 * 仍报竖屏宽度；用长边兜底，避免安全区被算成 0，导致右上角按钮被胶囊压住。
 *
 * 不做缓存：页面创建时可能还在竖屏坐标，旋转完成后再读一次才准确。
 */
export function readCapsuleMetrics() {
  let statusBarHeight = 0
  let windowWidth = 375
  let windowHeight = 0
  let navBarHeight = 44
  let capsuleSafeRight = 0

  try {
    if (typeof uni !== 'undefined' && typeof uni.getSystemInfoSync === 'function') {
      const info = uni.getSystemInfoSync()
      statusBarHeight = Number(info.statusBarHeight || 0)
      windowWidth = Number(info.windowWidth || info.screenWidth || 375)
      windowHeight = Number(info.windowHeight || info.screenHeight || 0)
    }
  } catch (_) {
    statusBarHeight = 0
  }

  try {
    if (typeof uni !== 'undefined' && typeof uni.getMenuButtonBoundingClientRect === 'function') {
      const rect = uni.getMenuButtonBoundingClientRect()
      if (rect && Number(rect.width) > 0) {
        const rectLeft = Number(rect.left || 0)
        const viewportWidth = rectLeft > windowWidth
          ? Math.max(windowWidth, windowHeight)
          : windowWidth
        capsuleSafeRight = Math.max(0, viewportWidth - rectLeft + 8)
        const verticalGap = Math.max(0, Number(rect.top || 0) - statusBarHeight)
        navBarHeight = Math.max(44, verticalGap * 2 + Number(rect.height || 32))
      }
    }
  } catch (_) {
    capsuleSafeRight = 0
  }

  if (
    capsuleSafeRight <= 0
    && typeof wx !== 'undefined'
    && typeof window === 'undefined'
    && typeof wx.getMenuButtonBoundingClientRect === 'function'
  ) {
    // 部分基础库/开发者工具在启动瞬间返回空胶囊坐标；给一个最小安全区，
    // 避免右上角按钮压到胶囊下面。
    capsuleSafeRight = 96
  }

  return { statusBarHeight, navBarHeight, capsuleSafeRight }
}
