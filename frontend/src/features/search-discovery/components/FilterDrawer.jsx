import Modal from '../../../shared/components/forms/Modal.jsx';
import SearchFiltersSidebar from './SearchFiltersSidebar.jsx';

export function FilterDrawer({
  isOpen,
  onClose,
  filters,
  onFilterChange,
  onReset,
  resultCount = 0,
}) {
  return (
    <Modal
      isOpen={isOpen}
      onClose={onClose}
      title="Filters"
      description="Adjust filters and apply them to the current search."
      className="filter-drawer-modal"
      footer={
        <button type="button" className="filter-drawer-apply" onClick={onClose}>
          Show {resultCount} {resultCount === 1 ? 'provider' : 'providers'}
        </button>
      }
    >
      <SearchFiltersSidebar
        filters={filters}
        onFilterChange={onFilterChange}
        onReset={onReset}
        isBudgetFilterDisabled={false}
      />
    </Modal>
  );
}

export default FilterDrawer;
