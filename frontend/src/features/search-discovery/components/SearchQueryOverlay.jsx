import { useState } from 'react';
import { Link } from 'react-router-dom';
import Modal from '../../../shared/components/forms/Modal.jsx';
import {
  clearRecentSearches,
  listRecentSearches,
  recordRecentSearch,
} from '../utils/recentSearches.js';

const SUGGESTIONS = ['Home cleaning', 'Electrical repair', 'Plumbing'];

export function SearchQueryOverlay({ isOpen, onClose, onSearch }) {
  const [service, setService] = useState('');
  const [location, setLocation] = useState('');
  const [when, setWhen] = useState('');
  const [coordinates, setCoordinates] = useState(null);
  const [recent, setRecent] = useState(() => listRecentSearches());

  const useCurrentLocation = () => {
    if (typeof navigator === 'undefined' || !navigator.geolocation) {
      setLocation('Near me');
      return;
    }
    navigator.geolocation.getCurrentPosition(
      (position) => {
        setLocation('Near me');
        setCoordinates({
          latitude: position.coords.latitude,
          longitude: position.coords.longitude,
        });
      },
      () => {
        setLocation('');
        setCoordinates(null);
      },
      { enableHighAccuracy: false, maximumAge: 300000, timeout: 5000 },
    );
  };

  const chooseSuggestion = (value) => {
    setService(value);
  };

  const chooseRecent = (entry) => {
    setService(entry.service);
    setLocation(entry.location);
    setCoordinates(null);
  };

  const handleClearRecent = () => {
    setRecent(clearRecentSearches());
  };

  const handleSubmit = (event) => {
    event.preventDefault();
    const trimmedService = service.trim();
    if (!trimmedService) return;

    setRecent(recordRecentSearch({ service: trimmedService, location: location.trim() }));
    onSearch?.({
      query: trimmedService,
      location: location.trim(),
      coordinates,
    });
    onClose?.();
  };

  return (
    <Modal
      isOpen={isOpen}
      onClose={onClose}
      title="Find local providers"
      description="Use a service and location. Timing is preview only and is confirmed during booking."
      className="search-query-overlay"
    >
      <form className="query-overlay-form" onSubmit={handleSubmit}>
        <div className="query-overlay-field">
          <label htmlFor="overlay-service">Service</label>
          <input
            id="overlay-service"
            type="text"
            value={service}
            onChange={(event) => setService(event.target.value)}
            placeholder="e.g. plumbing"
            maxLength={120}
          />
        </div>
        <div className="query-overlay-field">
          <label htmlFor="overlay-location">Location</label>
          <div className="query-overlay-location-row">
            <input
              id="overlay-location"
              type="text"
              value={location}
              onChange={(event) => setLocation(event.target.value)}
              placeholder="City or area"
              maxLength={120}
            />
            <button type="button" className="query-overlay-location-btn" onClick={useCurrentLocation}>
              Use my location
            </button>
          </div>
        </div>
        <div className="query-overlay-field">
          <label htmlFor="overlay-when">When (optional)</label>
          <input
            id="overlay-when"
            type="text"
            value={when}
            onChange={(event) => setWhen(event.target.value)}
            placeholder="Preview only — no slot is reserved"
            maxLength={80}
          />
        </div>

        <div className="query-overlay-suggestions" aria-label="Suggestions">
          {SUGGESTIONS.map((suggestion) => (
            <button
              type="button"
              key={suggestion}
              className="query-overlay-chip"
              onClick={() => chooseSuggestion(suggestion)}
            >
              {suggestion}
            </button>
          ))}
        </div>

        {recent.length > 0 && (
          <section className="query-overlay-recent" aria-label="Recent searches">
            <div className="query-overlay-recent-header">
              <h3>Recent searches</h3>
              <button
                type="button"
                aria-label="Clear all recent searches"
                onClick={handleClearRecent}
              >
                Clear all
              </button>
            </div>
            {recent.map((entry) => (
              <button
                type="button"
                className="query-overlay-recent-item"
                key={`${entry.service}|${entry.location}`}
                onClick={() => chooseRecent(entry)}
              >
                <span>{entry.service}</span>
                <small>{entry.location || 'Any location'}</small>
              </button>
            ))}
          </section>
        )}

        <div className="query-overlay-actions">
          <button type="submit" disabled={!service.trim()}>
            Find local providers
          </button>
          <Link to="/search/ai" onClick={onClose}>
            Use AI-assisted search
          </Link>
        </div>
      </form>
    </Modal>
  );
}

export default SearchQueryOverlay;
