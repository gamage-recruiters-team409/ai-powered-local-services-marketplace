const STORAGE_KEY = 'wp04.recentSearches.v1';
const MAX_RECENT_SEARCHES = 5;
const MAX_TEXT_LENGTH = 120;

function cleanText(value) {
  if (typeof value !== 'string') return '';
  return value.trim().slice(0, MAX_TEXT_LENGTH);
}

function keyFor(entry) {
  return `${entry.service.toLowerCase()}|${entry.location.toLowerCase()}`;
}

export function listRecentSearches() {
  try {
    const parsed = JSON.parse(localStorage.getItem(STORAGE_KEY) || '[]');
    if (!Array.isArray(parsed)) return [];

    return parsed
      .map((entry) => ({
        service: cleanText(entry?.service),
        location: cleanText(entry?.location),
      }))
      .filter((entry) => entry.service)
      .slice(0, MAX_RECENT_SEARCHES);
  } catch {
    return [];
  }
}

export function recordRecentSearch({ service, location = '' } = {}) {
  const entry = {
    service: cleanText(service),
    location: cleanText(location),
  };
  if (!entry.service) return listRecentSearches();

  const existing = listRecentSearches();
  const key = keyFor(entry);
  const withoutDuplicate = existing.filter(
    (recent) => keyFor(recent) !== key,
  );
  const next = [entry, ...withoutDuplicate].slice(0, MAX_RECENT_SEARCHES);

  try {
    localStorage.setItem(STORAGE_KEY, JSON.stringify(next));
  } catch {
    return next;
  }
  return next;
}

export function clearRecentSearches() {
  try {
    localStorage.removeItem(STORAGE_KEY);
  } catch {
    return [];
  }
  return [];
}

export { MAX_RECENT_SEARCHES };
