import { useLayoutEffect } from 'react'
import { useLocation } from 'react-router-dom'

/**
 * Opens a new page at the top. React Router keeps the scroll position between pages, so a link pressed low on
 * one page used to open the next page half-way down. Only a new path scrolls; a changed query (a filter chip,
 * a page number) keeps the position. Both the window and the layout's scrolling <main> are reset.
 */
export function useScrollTopOnPathChange() {
  const { pathname } = useLocation()

  useLayoutEffect(() => {
    const root = document.scrollingElement ?? document.documentElement
    if (root) {
      root.scrollTop = 0
    }
    document.querySelectorAll('main').forEach((main) => {
      main.scrollTop = 0
    })
  }, [pathname])
}
