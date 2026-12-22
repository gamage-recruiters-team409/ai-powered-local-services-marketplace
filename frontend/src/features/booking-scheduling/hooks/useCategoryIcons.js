import { useEffect, useState } from 'react'

import { getPublicCategories, resolveCategoryIconAsset } from '../../listings/services/listingService'

let categoriesRequest = null

/** Public categories (WP03), loaded once per session; a failure is not cached so the next page can try again. */
function loadCategories() {
  if (!categoriesRequest) {
    categoriesRequest = getPublicCategories()
      .then(({ categories }) => {
        const byId = new Map()
        ;(categories ?? []).forEach((root) => {
          byId.set(root.id, root)
          ;(root.subcategories ?? []).forEach((sub) => byId.set(sub.id, sub))
        })
        return byId
      })
      .catch(() => {
        categoriesRequest = null
        return new Map()
      })
  }
  return categoriesRequest
}

/** Test helper: forget the loaded categories. */
export function clearCategoryIconCache() {
  categoriesRequest = null
}

/**
 * The service category's icon for a booking row (the same icons the listings use, WP03).
 * Returns iconFor(categoryId) → image URL, or null while loading / for an unknown category (the row then keeps
 * its plain icon).
 */
export function useCategoryIcons() {
  const [categories, setCategories] = useState(null)

  useEffect(() => {
    let active = true
    loadCategories().then((byId) => {
      if (active) setCategories(byId)
    })
    return () => {
      active = false
    }
  }, [])

  return (categoryId) => {
    const category = categoryId && categories ? categories.get(categoryId) : null
    return category ? resolveCategoryIconAsset(category) : null
  }
}
