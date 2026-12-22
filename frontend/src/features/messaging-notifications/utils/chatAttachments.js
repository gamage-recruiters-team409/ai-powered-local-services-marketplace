export const CHAT_IMAGE_MAX_BYTES = 5 * 1024 * 1024;
const ALLOWED_MIME_TYPES = new Set(['image/jpeg', 'image/jpg', 'image/png', 'image/webp']);
const ALLOWED_EXTENSIONS = /\.(jpe?g|png|webp)$/i;

export function validateChatImageFile(file) {
  if (!file) {
    return 'Please select a JPEG, PNG, or WEBP image up to 5 MB.';
  }
  const type = typeof file.type === 'string' ? file.type.trim().toLowerCase() : '';
  const name = typeof file.name === 'string' ? file.name.trim() : '';
  const mimeAllowed = type ? ALLOWED_MIME_TYPES.has(type) : ALLOWED_EXTENSIONS.test(name);
  if (!mimeAllowed) {
    return 'Only JPEG, PNG, and WEBP image files are supported.';
  }
  if (typeof file.size !== 'number' || file.size <= 0) {
    return 'The selected image file is empty.';
  }
  if (file.size > CHAT_IMAGE_MAX_BYTES) {
    return 'Image exceeds the 5 MB chat upload limit.';
  }
  return null;
}

export function formatFileSize(bytes) {
  if (typeof bytes !== 'number' || !Number.isFinite(bytes) || bytes < 0) return '—';
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${Math.round(bytes / 1024)} KB`;
  return `${(bytes / (1024 * 1024)).toFixed(2)} MB`;
}
