import { useEffect, useId, useMemo, useRef, useState } from 'react';
import { createPortal } from 'react-dom';

import { Spinner, useToast } from '../../../shared/components/feedback';
import { formatFileSize, validateChatImageFile } from '../utils/chatAttachments';
import styles from './ImageAttachmentModal.module.css';

const MAX_CAPTION_LENGTH = 2000;
const FOCUSABLE = 'button, [href], input, select, textarea, [tabindex]:not([tabindex="-1"])';
const DELIVERY_UNCERTAIN_MESSAGE = 'The image upload timed out. It may still have been sent, so please check the conversation before trying again.';

function isTimeoutError(error) {
  const code = error?.code || error?.originalError?.code;
  return code === 'ECONNABORTED' || /timeout/i.test(error?.message || '');
}

function getFocusable(root) {
  return [...root.querySelectorAll(FOCUSABLE)].filter(
    (el) => !el.disabled && el.getAttribute('aria-hidden') !== 'true',
  );
}

function isolateBackground(keep) {
  const changed = [];
  for (const el of [...document.body.children]) {
    if (el === keep || el.tagName === 'SCRIPT') continue;
    changed.push({
      el,
      hadInert: el.hasAttribute('inert'),
      ariaHidden: el.getAttribute('aria-hidden'),
    });
    el.setAttribute('inert', '');
    el.setAttribute('aria-hidden', 'true');
  }
  return () => {
    for (const { el, hadInert, ariaHidden } of changed) {
      if (!hadInert) el.removeAttribute('inert');
      if (ariaHidden === null) el.removeAttribute('aria-hidden');
      else el.setAttribute('aria-hidden', ariaHidden);
    }
  };
}

function ImageAttachmentDialogBody({ initialFile = null, onClose, onSend }) {
  const [selectedFile, setSelectedFile] = useState(initialFile);
  const [caption, setCaption] = useState('');
  const [validationError, setValidationError] = useState(() =>
    initialFile ? validateChatImageFile(initialFile) : null);
  const [uploadError, setUploadError] = useState(null);
  const [deliveryUncertain, setDeliveryUncertain] = useState(false);
  const [uploading, setUploading] = useState(false);
  const [uploadProgress, setUploadProgress] = useState(0);
  const [loadingTick, setLoadingTick] = useState(0);
  const [uploadSucceeded, setUploadSucceeded] = useState(false);
  const finalizingRef = useRef(false);
  const toast = useToast();

  useEffect(() => {
    if (!uploading || uploadSucceeded) return undefined;

    const timer = window.setInterval(() => {
      setLoadingTick((tick) => tick + 1);
    }, 500);

    return () => window.clearInterval(timer);
  }, [uploading, uploadSucceeded]);

  const loadingDots = '.'.repeat((loadingTick % 3) + 1);

  const uploadStatus = uploadSucceeded
    ? 'Image sent successfully!'
    : uploadProgress >= 100
      ? `${loadingTick >= 8 ? 'Still processing' : 'Finalizing image'}${loadingDots}`
      : `Uploading image${loadingDots}`;

  const overlayRef = useRef(null);
  const dialogRef = useRef(null);
  const fileInputRef = useRef(null);
  const activeRef = useRef(true);
  const titleId = useId();
  const captionId = useId();

  const previewUrl = useMemo(() => {
    if (!selectedFile || validationError || typeof URL === 'undefined' || typeof URL.createObjectURL !== 'function') {
      return null;
    }
    return URL.createObjectURL(selectedFile);
  }, [selectedFile, validationError]);

  useEffect(() => {
    activeRef.current = true;
    return () => {
      activeRef.current = false;
    };
  }, []);

  useEffect(() => () => {
    if (previewUrl && typeof URL !== 'undefined' && typeof URL.revokeObjectURL === 'function') {
      URL.revokeObjectURL(previewUrl);
    }
  }, [previewUrl]);

  useEffect(() => {
    const overlay = overlayRef.current;
    const dialog = dialogRef.current;
    if (!overlay || !dialog) return undefined;
    const previous = document.activeElement;
    const restoreBackground = isolateBackground(overlay);
    const previousOverflow = document.body.style.overflow;
    document.body.style.overflow = 'hidden';

    const target = dialog.querySelector('[data-autofocus]') ?? getFocusable(dialog)[0] ?? dialog;
    target.focus();

    const keepFocusInside = (event) => {
      if (!overlay.contains(event.target)) {
        (getFocusable(dialog)[0] ?? dialog).focus();
      }
    };
    document.addEventListener('focusin', keepFocusInside);

    return () => {
      document.removeEventListener('focusin', keepFocusInside);
      restoreBackground();
      document.body.style.overflow = previousOverflow;
      previous?.focus?.();
    };
  }, []);

  const handleFileChange = (event) => {
    const file = event.target.files?.[0] || null;
    if (!file) return;
    setSelectedFile(file);
    setValidationError(validateChatImageFile(file));
    setUploadError(null);
    setDeliveryUncertain(false);
    setUploadProgress(0);
  };

  const handleSubmit = async (event) => {
    event?.preventDefault?.();
    if (uploading) return;
    const clientError = validateChatImageFile(selectedFile);
    if (clientError) {
      setValidationError(clientError);
      return;
    }
    finalizingRef.current = false;
    setLoadingTick(0);
    setUploadSucceeded(false);
    setUploading(true);
    setUploadError(null);
    setDeliveryUncertain(false);
    setUploadProgress(0);
    try {
      await onSend({
        file: selectedFile,
        body: caption.trim(),
        onUploadProgress: (event) => {
          const total = Number(event?.total);
          const loaded = Number(event?.loaded);
          if (Number.isFinite(total) && total > 0 && Number.isFinite(loaded)) {
            const progress = Math.min(100, Math.max(0, Math.floor((loaded / total) * 100)));
            if (progress >= 100 && !finalizingRef.current) {
              finalizingRef.current = true;
              setLoadingTick(0);
            }
            setUploadProgress(progress);
          }
        },
      });
      if (activeRef.current) {
        setUploadSucceeded(true);
        await new Promise((resolve) => window.setTimeout(resolve, 500));

        if (activeRef.current) {
          toast.success('Image sent successfully.');
          onClose();
        }
      }
    } catch (error) {
      if (activeRef.current) {
        const timedOut = isTimeoutError(error);
        setDeliveryUncertain(timedOut);
        setUploadError(timedOut
          ? DELIVERY_UNCERTAIN_MESSAGE
          : error?.message || 'Image upload failed. You can retry or send a text message instead.');
      }
    } finally {
      if (activeRef.current) {
        setUploading(false);
      }
    }
  };

  const handleKeyDown = (event) => {
    if (event.key === 'Escape' && !uploading) {
      event.preventDefault();
      onClose();
      return;
    }
    if (event.key === 'Tab' && dialogRef.current) {
      const focusable = getFocusable(dialogRef.current);
      if (focusable.length === 0) return;
      const first = focusable[0];
      const last = focusable[focusable.length - 1];
      if (event.shiftKey && document.activeElement === first) {
        event.preventDefault();
        last.focus();
      } else if (!event.shiftKey && document.activeElement === last) {
        event.preventDefault();
        first.focus();
      }
    }
  };

  const displayError = validationError || uploadError;
  const canSend = Boolean(selectedFile) && !validationError && !uploading;

  return createPortal(
    <div
      ref={overlayRef}
      className={styles.backdrop}
      onMouseDown={(event) => {
        if (event.target === overlayRef.current && !uploading) {
          onClose();
        }
      }}
    >
      <div
        ref={dialogRef}
        className={styles.dialog}
        role="dialog"
        aria-modal="true"
        aria-labelledby={titleId}
        tabIndex={-1}
        onKeyDown={handleKeyDown}
      >
        <div className={styles.header}>
          <h2 id={titleId} className={styles.title}>Send image attachment</h2>
          <button
            type="button"
            className={styles.closeButton}
            onClick={onClose}
            disabled={uploading}
            aria-label="Close attachment dialog"
          >
            ×
          </button>
        </div>

        <p className={styles.hint}>JPEG, PNG, or WEBP up to 5 MB.</p>

        <form onSubmit={handleSubmit}>
          <div className={styles.pickerBox}>
            <input
              ref={fileInputRef}
              type="file"
              accept="image/jpeg,image/png,image/webp,.jpg,.jpeg,.png,.webp"
              className={styles.hiddenInput}
              aria-label="Image file"
              onChange={handleFileChange}
              disabled={uploading}
            />

            {selectedFile && !validationError && previewUrl ? (
              <div className={styles.previewWrap}>
                <img
                  src={previewUrl}
                  alt={selectedFile.name || 'Selected attachment preview'}
                  className={styles.previewImage}
                />
                <div className={styles.fileMeta}>
                  <span className={styles.fileName} title={selectedFile.name}>{selectedFile.name}</span>
                  <span className={styles.fileSize}>{formatFileSize(selectedFile.size)}</span>
                </div>
              </div>
            ) : null}

            <button
              type="button"
              className={styles.chooseButton}
              data-autofocus
              onClick={() => fileInputRef.current?.click()}
              disabled={uploading}
            >
              {selectedFile ? 'Choose a different image' : 'Select image file'}
            </button>
          </div>

          <div className={styles.captionField}>
            <label htmlFor={captionId} className={styles.captionLabel}>
              Caption (optional)
            </label>
            <textarea
              id={captionId}
              className={styles.captionInput}
              rows={2}
              maxLength={MAX_CAPTION_LENGTH}
              value={caption}
              onChange={(event) => setCaption(event.target.value.slice(0, MAX_CAPTION_LENGTH))}
              placeholder="Add an optional note with your image..."
              disabled={uploading}
            />
            <div className={styles.captionFooter}>
              <span>{caption.length}/{MAX_CAPTION_LENGTH}</span>
            </div>
          </div>

          {displayError ? (
            <p className={styles.errorBox} role="alert">{displayError}</p>
          ) : null}

          {uploading ? (
            <div className={styles.uploadProgress}>
              <div className={styles.uploadProgressLabel}>
                <span aria-hidden="true">{uploadStatus}</span>
                <span className={styles.screenReaderStatus} role="status">
                  {uploadSucceeded ? 'Image sent successfully!' : uploadProgress >= 100 ? 'Finalizing image' : 'Uploading image'}
                </span>
              </div>
              <div
                className={styles.uploadTrack}
                role="progressbar"
                aria-label={uploadSucceeded ? 'Image upload complete' : 'Image upload in progress'}
                aria-valuenow={uploadSucceeded ? 100 : undefined}
              >
                <div className={uploadSucceeded ? styles.uploadComplete : styles.uploadIndicator} />
              </div>
            </div>
          ) : null}

          <div className={styles.actions}>
            <button
              type="button"
              className={styles.cancelButton}
              onClick={onClose}
              disabled={uploading}
            >
              Cancel
            </button>
            <button
              type={deliveryUncertain ? 'button' : 'submit'}
              className={styles.sendButton}
              disabled={!deliveryUncertain && !canSend}
              onClick={deliveryUncertain ? onClose : undefined}
            >
              {uploading ? (
                <>
                  {!uploadSucceeded && <Spinner size="sm" label="Uploading image" />}
                  <span>{uploadSucceeded ? 'Sent' : 'Uploading'}</span>
                </>
              ) : deliveryUncertain ? 'Check conversation' : uploadError ? 'Retry send' : 'Send image'}
            </button>
          </div>
        </form>
      </div>
    </div>,
    document.body,
  );
}

export function ImageAttachmentModal({ open, initialFile = null, onClose, onSend }) {
  if (!open) {
    return null;
  }
  return (
    <ImageAttachmentDialogBody
      key={initialFile ? `${initialFile.name}-${initialFile.size}-${initialFile.lastModified}` : 'empty'}
      initialFile={initialFile}
      onClose={onClose}
      onSend={onSend}
    />
  );
}

export default ImageAttachmentModal;
