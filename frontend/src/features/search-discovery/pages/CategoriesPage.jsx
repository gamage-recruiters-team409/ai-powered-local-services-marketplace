import { useState, useEffect } from 'react';
import { Link } from 'react-router-dom';
import LocalServeFooter from '../components/LocalServeFooter.jsx';
import LocalServeNavbar from '../components/LocalServeNavbar.jsx';
import { getCategoryCatalog } from '../services/categoryCatalogApi.js';
import { isFixtureModeEnabled } from '../services/searchAdapter.js';
import '../styles/categories.css';

function getFallbackCategories() {
  if (!isFixtureModeEnabled()) return [];
  return [
    {
      id: 'standard-clean',
      name: 'Home Cleaning',
      description: 'Recurring and one-time home cleaning services.',
      subcategories: [
        { id: 'standard-clean-sub', name: 'Standard Cleaning' },
        { id: 'deep-clean-sub', name: 'Deep Cleaning' },
      ],
    },
  ];
}

export function CategoriesPage() {
  const [categories, setCategories] = useState([]);
  const [error, setError] = useState('');
  const [isLoading, setIsLoading] = useState(true);

  useEffect(() => {
    let active = true;
    getCategoryCatalog()
      .then((data) => {
        if (!active) return;
        setCategories(data);
        setError('');
      })
      .catch(() => {
        if (!active) return;
        const fallback = getFallbackCategories();
        setCategories(fallback);
        setError(fallback.length === 0 ? 'Categories are unavailable right now. Please try again.' : '');
      })
      .finally(() => {
        if (active) setIsLoading(false);
      });
    return () => {
      active = false;
    };
  }, []);

  return (
    <div className="localserve-page-wrapper categories-page">
      <LocalServeNavbar />
      <main className="categories-main">
        <header className="categories-header">
          <span className="categories-eyebrow">Service categories</span>
          <h1>Browse services by category</h1>
          <p>Choose a category to start a provider search. Prices and provider availability are shown in live search results.</p>
        </header>

        {isLoading && <p className="categories-status" role="status">Loading categories…</p>}
        {!isLoading && error && <p className="categories-status categories-status-error" role="alert">{error}</p>}

        {!isLoading && !error && (
          <div className="categories-grid">
            {categories.map((category) => (
              <article key={category.id} className="category-tile">
                <div className="category-tile-header">
                  <h2>{category.name}</h2>
                  {category.subcategories.length > 0 && (
                    <span>{category.subcategories.length} subcategories</span>
                  )}
                </div>
                {category.description && <p className="category-description">{category.description}</p>}
                {category.subcategories.length > 0 && (
                  <div className="category-subchips" aria-label={`${category.name} subcategories`}>
                    {category.subcategories.map((subcategory) => (
                      <span key={subcategory.id} className="category-subchip">
                        {subcategory.name}
                      </span>
                    ))}
                  </div>
                )}
                <Link
                  className="category-find-link"
                  to={`/search?category=${encodeURIComponent(category.id)}&q=${encodeURIComponent(category.name)}`}
                >
                  Find providers
                </Link>
              </article>
            ))}
          </div>
        )}
      </main>
      <LocalServeFooter />
    </div>
  );
}

export default CategoriesPage;
