// @vitest-environment jsdom
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { ImageAttachmentModal } from './ImageAttachmentModal';

const { mockToastSuccess } = vi.hoisted(() => ({
  mockToastSuccess: vi.fn(),
}));

vi.mock('../../../shared/components/feedback', async (importOriginal) => ({
  ...(await importOriginal()),
  useToast: () => ({ success: mockToastSuccess }),
}));

describe('ImageAttachmentModal', () => {
  const originalCreateObjectUrl = URL.createObjectURL;
  const originalRevokeObjectUrl = URL.revokeObjectURL;

  beforeEach(() => {
    mockToastSuccess.mockClear();
    URL.createObjectURL = vi.fn(() => 'blob:mock-preview-url');
    URL.revokeObjectURL = vi.fn();
  });

  afterEach(() => {
    cleanup();
    vi.useRealTimers();
    URL.createObjectURL = originalCreateObjectUrl;
    URL.revokeObjectURL = originalRevokeObjectUrl;
  });

  it('rejects unsupported file formats and files larger than 5 MB with accessible alerts', () => {
    render(<ImageAttachmentModal open onClose={vi.fn()} onSend={vi.fn()} />);

    const input = screen.getByLabelText('Image file');
    const badFile = new File(['hello'], 'notes.txt', { type: 'text/plain' });
    fireEvent.change(input, { target: { files: [badFile] } });
    expect(screen.getByRole('alert').textContent).toContain('Only JPEG, PNG, and WEBP');
    expect(screen.getByRole('button', { name: 'Send image' }).disabled).toBe(true);

    const hugeFile = new File([new Uint8Array(5 * 1024 * 1024 + 1)], 'large.png', { type: 'image/png' });
    fireEvent.change(input, { target: { files: [hugeFile] } });
    expect(screen.getByRole('alert').textContent).toContain('5 MB');
    expect(screen.getByRole('button', { name: 'Send image' }).disabled).toBe(true);
  });

  it('renders preview and metadata, prevents duplicate submits, and revokes preview URL on close', async () => {
    let resolveUpload;
    const onSend = vi.fn(() => new Promise((resolve) => { resolveUpload = resolve; }));
    const onClose = vi.fn();

    const { rerender } = render(<ImageAttachmentModal open onClose={onClose} onSend={onSend} />);

    const validFile = new File([new Uint8Array([0x89, 0x50, 0x4e, 0x47])], 'leak.png', { type: 'image/png' });
    fireEvent.change(screen.getByLabelText('Image file'), { target: { files: [validFile] } });

    expect(screen.getByAltText('leak.png').getAttribute('src')).toBe('blob:mock-preview-url');
    expect(screen.getByText('leak.png')).toBeTruthy();

    fireEvent.change(screen.getByLabelText('Caption (optional)'), { target: { value: 'Under kitchen sink' } });
    const sendBtn = screen.getByRole('button', { name: 'Send image' });
    expect(sendBtn.disabled).toBe(false);

    fireEvent.click(sendBtn);
    fireEvent.click(sendBtn);

    expect(onSend).toHaveBeenCalledTimes(1);
    expect(onSend).toHaveBeenCalledWith(expect.objectContaining({ file: validFile, body: 'Under kitchen sink' }));
    const { onUploadProgress } = onSend.mock.calls[0][0];
    expect(onUploadProgress).toEqual(expect.any(Function));
    await act(async () => { onUploadProgress({ loaded: 45, total: 100 }); });
    expect(screen.getByRole('progressbar').hasAttribute('aria-valuenow')).toBe(false);
    expect(screen.getByRole('status', { name: '' }).textContent).toBe('Uploading image');
    expect(mockToastSuccess).not.toHaveBeenCalled();

    await act(async () => { onUploadProgress({ loaded: 100, total: 100 }); });

    expect(screen.getByRole('status', { name: '' }).textContent).toBe('Finalizing image');
    expect(screen.getByRole('progressbar').hasAttribute('aria-valuenow')).toBe(false);
    expect(onClose).not.toHaveBeenCalled();
    expect(mockToastSuccess).not.toHaveBeenCalled();

    await act(async () => { resolveUpload(); });

    expect(screen.getByRole('progressbar').getAttribute('aria-valuenow')).toBe('100');
    expect(screen.getByRole('status', { name: '' }).textContent).toBe('Image sent successfully!');
    expect(screen.getByRole('button', { name: 'Sent' }).disabled).toBe(true);
    expect(onClose).not.toHaveBeenCalled();
    expect(mockToastSuccess).not.toHaveBeenCalled();

    await waitFor(() => expect(onClose).toHaveBeenCalledTimes(1), { timeout: 2000 });

    expect(mockToastSuccess).toHaveBeenCalledTimes(1);
    expect(mockToastSuccess).toHaveBeenCalledWith('Image sent successfully.');
    expect(onClose).toHaveBeenCalledTimes(1);
    rerender(<ImageAttachmentModal open={false} onClose={onClose} onSend={onSend} />);
    expect(URL.revokeObjectURL).toHaveBeenCalledWith('blob:mock-preview-url');
  });

  it('does not reset finalization when upload progress repeatedly reaches 100%', async () => {
    vi.useFakeTimers();
    const onSend = vi.fn(() => new Promise(() => {}));
    const onClose = vi.fn();
    const validFile = new File([new Uint8Array([0xff, 0xd8, 0xff])], 'photo.jpg', { type: 'image/jpeg' });

    render(<ImageAttachmentModal open initialFile={validFile} onClose={onClose} onSend={onSend} />);
    fireEvent.click(screen.getByRole('button', { name: 'Send image' }));

    const { onUploadProgress } = onSend.mock.calls[0][0];
    await act(async () => {
      onUploadProgress({ loaded: 100, total: 100 });
      await vi.advanceTimersByTimeAsync(4000);
    });

    expect(screen.getByText('Still processing...')).toBeTruthy();

    await act(async () => {
      onUploadProgress({ loaded: 100, total: 100 });
      onUploadProgress({ loaded: 100, total: 100 });
    });

    expect(screen.getByText('Still processing...')).toBeTruthy();
    await act(async () => { await vi.advanceTimersByTimeAsync(500); });
    expect(screen.getByText('Still processing.')).toBeTruthy();
    expect(onClose).not.toHaveBeenCalled();
  });

  it('shows upload error and supports retry without discarding the image', async () => {
    const onSend = vi.fn()
      .mockRejectedValueOnce(new Error('Image storage temporarily unavailable'))
      .mockResolvedValueOnce({ id: 'm1' });
    const onClose = vi.fn();

    const validFile = new File([new Uint8Array([0xff, 0xd8, 0xff])], 'photo.jpg', { type: 'image/jpeg' });
    render(<ImageAttachmentModal open initialFile={validFile} onClose={onClose} onSend={onSend} />);

    fireEvent.click(screen.getByRole('button', { name: 'Send image' }));
    expect(await screen.findByRole('alert')).toBeTruthy();
    expect(onClose).not.toHaveBeenCalled();
    expect(mockToastSuccess).not.toHaveBeenCalled();

    const retryButton = screen.getByRole('button', { name: 'Retry send' });
    fireEvent.click(retryButton);
    await waitFor(() => expect(onClose).toHaveBeenCalledTimes(1), { timeout: 2000 });
  });

  it('resets upload progress and finalization state when retrying after a 100% upload fails', async () => {
    let rejectFirstUpload;
    let resolveRetry;
    const onSend = vi.fn()
      .mockImplementationOnce(() => new Promise((resolve, reject) => { rejectFirstUpload = reject; }))
      .mockImplementationOnce(() => new Promise((resolve) => { resolveRetry = resolve; }));
    const onClose = vi.fn();
    const validFile = new File([new Uint8Array([0xff, 0xd8, 0xff])], 'photo.jpg', { type: 'image/jpeg' });
    render(<ImageAttachmentModal open initialFile={validFile} onClose={onClose} onSend={onSend} />);

    fireEvent.change(screen.getByLabelText('Caption (optional)'), { target: { value: 'Pipe leak' } });
    fireEvent.click(screen.getByRole('button', { name: 'Send image' }));
    const firstAttempt = onSend.mock.calls[0][0];
    await act(async () => { firstAttempt.onUploadProgress({ loaded: 100, total: 100 }); });
    expect(screen.getByRole('status', { name: '' }).textContent).toBe('Finalizing image');

    await act(async () => { rejectFirstUpload(new Error('Image storage temporarily unavailable')); });
    expect((await screen.findByRole('alert')).textContent).toBe('Image storage temporarily unavailable');

    fireEvent.click(screen.getByRole('button', { name: 'Retry send' }));

    expect(onSend).toHaveBeenCalledTimes(2);
    const retryAttempt = onSend.mock.calls[1][0];
    expect(retryAttempt).toEqual(expect.objectContaining({ file: validFile, body: 'Pipe leak' }));
    expect(screen.queryByRole('alert')).toBeNull();
    expect(screen.getByRole('status', { name: '' }).textContent).toBe('Uploading image');
    expect(screen.getByRole('progressbar').getAttribute('aria-label')).toBe('Image upload in progress');
    expect(screen.getByRole('progressbar').hasAttribute('aria-valuenow')).toBe(false);

    await act(async () => { retryAttempt.onUploadProgress({ loaded: 25, total: 100 }); });
    expect(screen.getByRole('status', { name: '' }).textContent).toBe('Uploading image');

    await act(async () => { retryAttempt.onUploadProgress({ loaded: 100, total: 100 }); });
    expect(screen.getByRole('status', { name: '' }).textContent).toBe('Finalizing image');

    await act(async () => { resolveRetry({ id: 'm1' }); });

    expect(screen.getByRole('status', { name: '' }).textContent).toBe('Image sent successfully!');
    expect(screen.getByRole('progressbar').getAttribute('aria-valuenow')).toBe('100');
    await waitFor(() => expect(onClose).toHaveBeenCalledTimes(1), { timeout: 2000 });
    expect(mockToastSuccess).toHaveBeenCalledWith('Image sent successfully.');
  });

  it('explains uncertain delivery after a timeout and sends the user back to the conversation', async () => {
    const onClose = vi.fn();
    const validFile = new File([new Uint8Array([0xff, 0xd8, 0xff])], 'photo.jpg', { type: 'image/jpeg' });
    render(
      <ImageAttachmentModal
        open
        initialFile={validFile}
        onClose={onClose}
        onSend={vi.fn().mockRejectedValue({ code: 'ECONNABORTED', message: 'timeout of 60000ms exceeded' })}
      />,
    );

    fireEvent.click(screen.getByRole('button', { name: 'Send image' }));
    expect(await screen.findByText(/may still have been sent/i)).toBeTruthy();
    fireEvent.click(screen.getByRole('button', { name: 'Check conversation' }));
    expect(onClose).toHaveBeenCalledTimes(1);
  });
});
