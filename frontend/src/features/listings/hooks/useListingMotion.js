import { useEffect, useRef, useState } from 'react'

function prefersReducedMotion() {
  if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') {
    return true
  }
  return window.matchMedia('(prefers-reduced-motion: reduce)').matches
}

/**
 * Smoothly rolls a numeric display value toward `target` using cubic ease-out
 * via requestAnimationFrame. Immediately returns `target` under reduced-motion or JSDOM.
 */
export function useAnimatedNumber(target, durationMs = 280) {
  const numericTarget = Number.isFinite(Number(target)) ? Number(target) : 0
  const [animatedValue, setAnimatedValue] = useState(numericTarget)
  const previousRef = useRef(numericTarget)
  const canAnimate =
    !prefersReducedMotion() &&
    typeof window !== 'undefined' &&
    typeof window.requestAnimationFrame === 'function'

  useEffect(() => {
    const startVal = previousRef.current
    if (!canAnimate || startVal === numericTarget) {
      previousRef.current = numericTarget
      return undefined
    }

    let frameId = 0
    const startTime = performance.now()

    const tick = (now) => {
      const elapsed = now - startTime
      const progress = Math.min(1, elapsed / durationMs)
      const eased = 1 - Math.pow(1 - progress, 3)
      const next = startVal + (numericTarget - startVal) * eased
      setAnimatedValue(next)
      if (progress < 1) {
        frameId = window.requestAnimationFrame(tick)
      } else {
        previousRef.current = numericTarget
        setAnimatedValue(numericTarget)
      }
    }

    frameId = window.requestAnimationFrame(tick)
    return () => {
      if (frameId) window.cancelAnimationFrame(frameId)
      previousRef.current = numericTarget
    }
  }, [canAnimate, numericTarget, durationMs])

  return canAnimate ? animatedValue : numericTarget
}

/**
 * Measures the `[data-slide-key="<activeKey>"]` button inside `containerRef`
 * in 2D (`offsetLeft`, `offsetTop`, `offsetWidth`, `offsetHeight`) so gliding pill
 * indicators stay accurate even when flex toolbars wrap across multiple rows on tablet/mobile.
 */
export function useSlidingIndicator(containerRef, activeKey, depSignature = '') {
  const [indicator, setIndicator] = useState({ left: 0, top: 0, width: 0, height: 0, ready: false })

  useEffect(() => {
    if (typeof window === 'undefined') return undefined

    const container = containerRef?.current
    const targetKey = String(activeKey ?? '')

    const measure = () => {
      const currentContainer = containerRef?.current
      if (!currentContainer) return
      const candidates = currentContainer.querySelectorAll('[data-slide-key]')
      const activeNode = Array.from(candidates).find(
        (node) => node.dataset.slideKey === targetKey,
      )
      if (!activeNode) {
        setIndicator((prev) => (prev.ready ? { ...prev, ready: false } : prev))
        return
      }
      const left = activeNode.offsetLeft
      const top = activeNode.offsetTop
      const width = activeNode.offsetWidth
      const height = activeNode.offsetHeight
      if (width > 0 && height > 0) {
        setIndicator((prev) =>
          prev.left === left &&
          prev.top === top &&
          prev.width === width &&
          prev.height === height &&
          prev.ready
            ? prev
            : { left, top, width, height, ready: true },
        )
      }
    }

    const frameId = window.requestAnimationFrame(measure)
    window.addEventListener('resize', measure)
    let resizeObserver = null
    if (container && typeof ResizeObserver === 'function') {
      resizeObserver = new ResizeObserver(measure)
      resizeObserver.observe(container)
    }

    return () => {
      window.cancelAnimationFrame(frameId)
      window.removeEventListener('resize', measure)
      resizeObserver?.disconnect()
    }
  }, [containerRef, activeKey, depSignature])

  return indicator.ready
    ? {
        width: `${indicator.width}px`,
        height: `${indicator.height}px`,
        transform: `translate(${indicator.left}px, ${indicator.top}px)`,
        opacity: 1,
      }
    : { opacity: 0 }
}

const FOCUSABLE_SELECTOR = [
  'a[href]',
  'button:not([disabled])',
  'input:not([disabled]):not([type="hidden"])',
  'select:not([disabled])',
  'textarea:not([disabled])',
  '[tabindex]:not([tabindex="-1"])',
].join(', ')

/**
 * WCAG 2.1 AA modal focus trap: moves initial focus inside the open dialog,
 * cycles Tab / Shift+Tab strictly within dialog descendants, locks body scroll,
 * and restores focus to the triggering element on close.
 */
export function useModalFocusTrap(isOpen, dialogRef) {
  useEffect(() => {
    if (!isOpen || typeof document === 'undefined') return undefined

    const previousFocus = document.activeElement instanceof HTMLElement ? document.activeElement : null
    const previousOverflow = document.body.style.overflow
    document.body.style.overflow = 'hidden'

    const getFocusable = () => {
      const dialog = dialogRef?.current
      if (!dialog) return []
      return Array.from(dialog.querySelectorAll(FOCUSABLE_SELECTOR)).filter(
        (el) => el instanceof HTMLElement && !el.hasAttribute('disabled') && el.getAttribute('aria-hidden') !== 'true',
      )
    }

    const focusInitial = () => {
      const dialog = dialogRef?.current
      if (!dialog) return
      const focusables = getFocusable()
      if (focusables.length > 0) {
        focusables[0].focus()
      } else {
        dialog.focus()
      }
    }

    const frameId = typeof window !== 'undefined' && typeof window.requestAnimationFrame === 'function'
      ? window.requestAnimationFrame(focusInitial)
      : 0
    if (!frameId) {
      focusInitial()
    }

    const handleKeyDown = (event) => {
      if (event.key !== 'Tab') return
      const dialog = dialogRef?.current
      if (!dialog) return
      const focusables = getFocusable()
      if (focusables.length === 0) {
        event.preventDefault()
        dialog.focus()
        return
      }
      const first = focusables[0]
      const last = focusables[focusables.length - 1]
      const active = document.activeElement

      if (event.shiftKey) {
        if (active === first || !dialog.contains(active)) {
          event.preventDefault()
          last.focus()
        }
      } else if (active === last || !dialog.contains(active)) {
        event.preventDefault()
        first.focus()
      }
    }

    document.addEventListener('keydown', handleKeyDown)
    return () => {
      if (frameId && typeof window !== 'undefined' && typeof window.cancelAnimationFrame === 'function') {
        window.cancelAnimationFrame(frameId)
      }
      document.removeEventListener('keydown', handleKeyDown)
      document.body.style.overflow = previousOverflow
      if (previousFocus && previousFocus.isConnected) {
        previousFocus.focus()
      }
    }
  }, [isOpen, dialogRef])
}
