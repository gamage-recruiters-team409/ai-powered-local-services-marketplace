import apiClient from '../../../shared/services/apiClient.js';

let categoryCatalogPromise = null;

function normalizeCategory(value) {
  const source = value && typeof value === 'object' ? value : {};
  const id = source.id ?? source.slug ?? source.name;
  if (typeof id !== 'string' || !id.trim()) return null;

  const subcategories = Array.isArray(source.subcategories)
    ? source.subcategories.map(normalizeCategory).filter(Boolean)
    : [];

  return {
    id,
    name: typeof source.name === 'string' ? source.name : id,
    slug: typeof source.slug === 'string' ? source.slug : null,
    description: typeof source.description === 'string' ? source.description : null,
    icon: typeof source.icon === 'string' ? source.icon : null,
    active: source.active !== false,
    subcategories,
  };
}

export function getCategoryCatalog(signal) {
  if (!categoryCatalogPromise) {
    categoryCatalogPromise = apiClient
      .get('/categories', { signal, _skipAuth: true })
      .then((response) => {
        const data = Array.isArray(response?.data) ? response.data : [];
        return data.map(normalizeCategory).filter(Boolean);
      })
      .catch((failure) => {
        categoryCatalogPromise = null;
        throw failure;
      });
  }
  return categoryCatalogPromise;
}

export async function resolveCategoryId(value, signal) {
  const query = typeof value === 'string' ? value.trim() : '';
  if (!query) return null;

  const categories = await getCategoryCatalog(signal);
  const allCategories = categories.flatMap((category) => [
    category,
    ...category.subcategories.map((subcategory) => ({ ...subcategory, parent: category.name })),
  ]);
  const match = allCategories.find((category) =>
    [category.id, category.slug, category.name].some(
      (candidate) => typeof candidate === 'string' && candidate.toLowerCase() === query.toLowerCase(),
    ),
  );

  return match?.id ?? query;
}
