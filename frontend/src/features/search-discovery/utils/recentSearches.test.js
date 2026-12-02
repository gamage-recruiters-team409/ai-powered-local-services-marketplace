// @vitest-environment jsdom
import { beforeEach, describe, expect, it } from 'vitest';
import {
  MAX_RECENT_SEARCHES,
  clearRecentSearches,
  listRecentSearches,
  recordRecentSearch,
} from './recentSearches.js';

const STORAGE_KEY = 'wp04.recentSearches.v1';

describe('recentSearches', () => {
  beforeEach(() => {
    localStorage.clear();
  });

  it('stores only service and location text', () => {
    recordRecentSearch({ service: 'Plumber', location: 'Colombo', extra: 'secret' });

    const stored = JSON.parse(localStorage.getItem(STORAGE_KEY));
    expect(stored).toEqual([{ service: 'Plumber', location: 'Colombo' }]);
    expect(JSON.stringify(stored)).not.toContain('secret');
  });

  it('deduplicates case-insensitively and keeps the newest first', () => {
    recordRecentSearch({ service: 'Plumber', location: 'Colombo' });
    recordRecentSearch({ service: 'Electrician', location: 'Kandy' });
    recordRecentSearch({ service: 'plumber', location: 'colombo' });

    expect(listRecentSearches()).toEqual([
      { service: 'plumber', location: 'colombo' },
      { service: 'Electrician', location: 'Kandy' },
    ]);
  });

  it('caps the list at five entries', () => {
    for (let index = 0; index < 8; index += 1) {
      recordRecentSearch({ service: `Service ${index}`, location: 'Colombo' });
    }

    expect(listRecentSearches()).toHaveLength(MAX_RECENT_SEARCHES);
    expect(listRecentSearches()[0].service).toBe('Service 7');
  });

  it('clears all entries and ignores malformed storage', () => {
    recordRecentSearch({ service: 'Plumber', location: 'Colombo' });
    expect(clearRecentSearches()).toEqual([]);
    expect(listRecentSearches()).toEqual([]);

    localStorage.setItem(STORAGE_KEY, '{not json');
    expect(listRecentSearches()).toEqual([]);
  });
});
