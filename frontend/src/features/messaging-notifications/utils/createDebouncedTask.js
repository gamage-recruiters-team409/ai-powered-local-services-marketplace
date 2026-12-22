/**
 * Creates a debounced scheduler with a cancel() method for safe effect cleanup.
 *
 * @param {Function} task callback to run after delayMs of inactivity
 * @param {number} [delayMs=250] debounce window in milliseconds
 * @returns {Function & { cancel: () => void }}
 */
export function createDebouncedTask(task, delayMs = 250) {
  let timerId = null;

  const schedule = (...args) => {
    if (timerId !== null) {
      clearTimeout(timerId);
    }
    timerId = setTimeout(() => {
      timerId = null;
      task(...args);
    }, delayMs);
  };

  schedule.cancel = () => {
    if (timerId !== null) {
      clearTimeout(timerId);
      timerId = null;
    }
  };

  return schedule;
}

export default createDebouncedTask;
