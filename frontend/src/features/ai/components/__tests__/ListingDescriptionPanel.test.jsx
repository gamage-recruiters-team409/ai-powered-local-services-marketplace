// @vitest-environment jsdom

import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, fireEvent, waitFor, act } from '@testing-library/react';
import ListingDescriptionPanel from '../ListingDescriptionPanel';
import * as aiApi from '../../services/aiApi';

vi.mock('../../services/aiApi');

describe('ListingDescriptionPanel', () => {
  const defaultProps = {
    open: true,
    onClose: vi.fn(),
    initialTitle: 'Emergency Pipe Leak Repair',
    initialCategoryName: 'Plumbing & Water Systems',
    initialDescription: 'Existing leak inspection and pipe maintenance.',
    onUseDescription: vi.fn()
  };

  beforeEach(() => {
    vi.clearAllMocks();
  });

  it('does not render when open is false', () => {
    render(<ListingDescriptionPanel {...defaultProps} open={false} />);
    expect(screen.queryByRole('dialog')).toBeNull();
  });

  it('renders correctly when open and does not call API on mount', () => {
    render(<ListingDescriptionPanel {...defaultProps} />);

    expect(screen.getByRole('dialog')).toBeTruthy();
    expect(screen.getByText('AI suggestions')).toBeTruthy();
    expect(screen.getByText('AI-generated')).toBeTruthy();
    expect(screen.getByDisplayValue('Emergency Pipe Leak Repair')).toBeTruthy();
    expect(screen.getByText(/Improve my current description/i)).toBeTruthy();

    expect(aiApi.generateListingDescription).not.toHaveBeenCalled();
  });

  it('generate sends trimmed payload with selected tone and length', async () => {
    vi.spyOn(aiApi, 'generateListingDescription').mockResolvedValueOnce({
      description: 'Comprehensive emergency pipe repair service...',
      generatedAt: '2026-11-29T10:00:00Z',
      cached: false,
      remainingToday: 4,
      screeningIssues: []
    });

    render(<ListingDescriptionPanel {...defaultProps} />);

    // Modify key points
    const keyPointsInput = screen.getByPlaceholderText(/genuine spare parts/i);
    fireEvent.change(keyPointsInput, { target: { value: '  Fast response in Colombo  ' } });

    // Select tone and length
    const toneSelect = screen.getByLabelText(/Tone/i);
    fireEvent.change(toneSelect, { target: { value: 'PERSUASIVE' } });

    const lengthSelect = screen.getByLabelText(/Length/i);
    fireEvent.change(lengthSelect, { target: { value: 'LONG' } });

    // Click generate
    const generateBtn = screen.getByRole('button', { name: /generate description/i });
    fireEvent.click(generateBtn);

    await waitFor(() => {
      expect(aiApi.generateListingDescription).toHaveBeenCalledWith({
        title: 'Emergency Pipe Leak Repair',
        categoryName: 'Plumbing & Water Systems',
        keyPoints: 'Fast response in Colombo',
        existingDescription: 'Existing leak inspection and pipe maintenance.',
        tone: 'PERSUASIVE',
        length: 'LONG',
        regenerate: false
      });
    });
  });

  it('disables generate button when title is blank', () => {
    render(<ListingDescriptionPanel {...defaultProps} initialTitle="" />);

    const titleInput = screen.getByPlaceholderText(/Professional AC Repair/i);
    fireEvent.change(titleInput, { target: { value: '   ' } });

    const generateBtn = screen.getByRole('button', { name: /generate description/i });
    expect(generateBtn.disabled).toBe(true);
  });

  it('shows loading state with skeleton and aria-busy while request is in flight', async () => {
    let resolvePromise;
    const promise = new Promise((resolve) => {
      resolvePromise = resolve;
    });
    vi.spyOn(aiApi, 'generateListingDescription').mockReturnValueOnce(promise);

    render(<ListingDescriptionPanel {...defaultProps} />);

    fireEvent.click(screen.getByRole('button', { name: /generate description/i }));

    expect(screen.getByTestId('loading-state')).toBeTruthy();
    expect(screen.getByText('Generating suggestions...')).toBeTruthy();
    expect(screen.getByText('This usually takes a few seconds.')).toBeTruthy();

    await act(async () => {
      resolvePromise({
        description: 'Generated text result.',
        cached: false,
        remainingToday: 3,
        screeningIssues: []
      });
    });

    await waitFor(() => {
      expect(screen.getByText('Generated text result.')).toBeTruthy();
    });
  });

  it('shows the slow-loading status after 8 seconds and clears it when the request resolves', async () => {
    vi.useFakeTimers();
    let unmount;
    let resolveRequest;
    const pendingRequest = new Promise((resolve) => {
      resolveRequest = resolve;
    });

    try {
      const rendered = render(<ListingDescriptionPanel {...defaultProps} />);
      unmount = rendered.unmount;
      vi.spyOn(aiApi, 'generateListingDescription').mockReturnValueOnce(pendingRequest);

      fireEvent.click(screen.getByRole('button', { name: /generate description/i }));

      expect(screen.queryByRole('status')).toBeNull();

      await act(async () => {
        await vi.advanceTimersByTimeAsync(8000);
      });

      expect(screen.getByRole('status').textContent).toBe(
        'Still working, this can take up to a minute. Please keep this panel open.'
      );

      await act(async () => {
        resolveRequest({
          description: 'Generated after the delay.',
          cached: false,
          remainingToday: 3,
          screeningIssues: []
        });
        await pendingRequest;
      });

      expect(screen.queryByRole('status')).toBeNull();
    } finally {
      if (unmount) unmount();
      vi.useRealTimers();
    }
  });

  it('renders result, allows editing, live updates character counter', async () => {
    vi.spyOn(aiApi, 'generateListingDescription').mockResolvedValueOnce({
      description: 'Initial suggested description.',
      cached: true,
      remainingToday: 2,
      screeningIssues: []
    });

    render(<ListingDescriptionPanel {...defaultProps} />);

    fireEvent.click(screen.getByRole('button', { name: /generate description/i }));

    await waitFor(() => {
      expect(screen.getByDisplayValue('Initial suggested description.')).toBeTruthy();
    });

    expect(screen.getByText('(From cache)')).toBeTruthy();
    expect(screen.getByText(/2 generations left today/i)).toBeTruthy();
    expect(screen.getByText('AI suggestions are advisory. Review before publishing.')).toBeTruthy();

    // Edit textarea
    const textarea = screen.getByPlaceholderText('Generated description...');
    fireEvent.change(textarea, { target: { value: 'Updated description text.' } });

    expect(textarea.value).toBe('Updated description text.');
    expect(screen.getByText((content) => content.includes('25 / 3000 characters'))).toBeTruthy();
  });

  it('calls onUseDescription with edited text and closes panel', async () => {
    vi.spyOn(aiApi, 'generateListingDescription').mockResolvedValueOnce({
      description: 'Suggested text.',
      cached: false,
      remainingToday: 3,
      screeningIssues: []
    });

    render(<ListingDescriptionPanel {...defaultProps} />);

    fireEvent.click(screen.getByRole('button', { name: /generate description/i }));

    await waitFor(() => {
      expect(screen.getByDisplayValue('Suggested text.')).toBeTruthy();
    });

    const textarea = screen.getByPlaceholderText('Generated description...');
    fireEvent.change(textarea, { target: { value: 'Final customized text.' } });

    const useBtn = screen.getByRole('button', { name: /Use this text/i });
    fireEvent.click(useBtn);

    expect(defaultProps.onUseDescription).toHaveBeenCalledWith('Final customized text.', 'Emergency Pipe Leak Repair');
    expect(defaultProps.onClose).toHaveBeenCalled();
  });

  it('disables or hides Use button when description is empty or exceeds 3000 chars', async () => {
    vi.spyOn(aiApi, 'generateListingDescription').mockResolvedValueOnce({
      description: 'A'.repeat(3001),
      cached: false,
      remainingToday: 1,
      screeningIssues: []
    });

    render(<ListingDescriptionPanel {...defaultProps} />);

    fireEvent.click(screen.getByRole('button', { name: /generate description/i }));

    await waitFor(() => {
      expect(screen.getByText('3001 / 3000 characters')).toBeTruthy();
    });

    // Over 3000 chars -> Use button not shown
    expect(screen.queryByRole('button', { name: /Use this text/i })).toBeNull();

    // Empty text -> Use button not shown
    const textarea = screen.getByPlaceholderText('Generated description...');
    fireEvent.change(textarea, { target: { value: '   ' } });
    expect(screen.queryByRole('button', { name: /Use this text/i })).toBeNull();
  });

  it('clicking Regenerate sends regenerate: true', async () => {
    vi.spyOn(aiApi, 'generateListingDescription')
      .mockResolvedValueOnce({
        description: 'First generation text.',
        cached: false,
        remainingToday: 3,
        screeningIssues: []
      })
      .mockResolvedValueOnce({
        description: 'Second regenerated text.',
        cached: false,
        remainingToday: 2,
        screeningIssues: []
      });

    render(<ListingDescriptionPanel {...defaultProps} />);

    fireEvent.click(screen.getByRole('button', { name: /generate description/i }));

    await waitFor(() => {
      expect(screen.getByDisplayValue('First generation text.')).toBeTruthy();
    });

    const regenBtn = screen.getByRole('button', { name: /Regenerate/i });
    fireEvent.click(regenBtn);

    await waitFor(() => {
      expect(aiApi.generateListingDescription).toHaveBeenLastCalledWith(
        expect.objectContaining({ regenerate: true })
      );
      expect(screen.getByDisplayValue('Second regenerated text.')).toBeTruthy();
    });
  });

  it('displays screening issues box when warnings are returned', async () => {
    vi.spyOn(aiApi, 'generateListingDescription').mockResolvedValueOnce({
      description: 'Contact me at 0771234567.',
      cached: false,
      remainingToday: 1,
      screeningIssues: ['PHONE_NUMBER_DETECTED: Listing content appears to include a phone number']
    });

    render(<ListingDescriptionPanel {...defaultProps} />);

    fireEvent.click(screen.getByRole('button', { name: /generate description/i }));

    await waitFor(() => {
      expect(screen.getByTestId('screening-box')).toBeTruthy();
      expect(screen.getByText(/Contact information warning/i)).toBeTruthy();
      expect(screen.getByText(/PHONE_NUMBER_DETECTED/i)).toBeTruthy();
    });
  });

  it('handles 429 AI_LIMIT_REACHED error with daily limit message, countdown, and disabled retry', async () => {
    const rateLimitError = new Error('Daily limit reached');
    rateLimitError.status = 429;
    rateLimitError.code = 'AI_LIMIT_REACHED';
    rateLimitError.retryAfterSeconds = 30;

    vi.spyOn(aiApi, 'generateListingDescription').mockRejectedValueOnce(rateLimitError);

    render(<ListingDescriptionPanel {...defaultProps} />);

    fireEvent.click(screen.getByRole('button', { name: /generate description/i }));

    await waitFor(() => {
      expect(screen.getByText('Daily AI limit reached')).toBeTruthy();
      expect(
        screen.getByText('You have used all AI suggestions for today. Try again tomorrow.')
      ).toBeTruthy();
    });

    const retryBtn = screen.getByRole('button', { name: /Wait 30s/i });
    expect(retryBtn.disabled).toBe(true);
  });

  it('handles 429 RATE_LIMITED error with AI is busy message, countdown, and disabled retry', async () => {
    const rateLimitError = new Error('AI busy');
    rateLimitError.status = 429;
    rateLimitError.code = 'RATE_LIMITED';
    rateLimitError.retryAfterSeconds = 45;

    vi.spyOn(aiApi, 'generateListingDescription').mockRejectedValueOnce(rateLimitError);

    render(<ListingDescriptionPanel {...defaultProps} />);

    fireEvent.click(screen.getByRole('button', { name: /generate description/i }));

    await waitFor(() => {
      expect(screen.getByText('AI is busy right now')).toBeTruthy();
      expect(
        screen.getByText('Too many requests. Please wait 45s before trying again.')
      ).toBeTruthy();
    });

    const retryBtn = screen.getByRole('button', { name: /Wait 45s/i });
    expect(retryBtn.disabled).toBe(true);
  });

  it('handles 503 error with Try again button that retries generation', async () => {
    const error503 = new Error('Unavailable');
    error503.status = 503;
    error503.code = 'AI_UNAVAILABLE';

    vi.spyOn(aiApi, 'generateListingDescription').mockRejectedValueOnce(error503);

    render(<ListingDescriptionPanel {...defaultProps} />);

    fireEvent.click(screen.getByRole('button', { name: /generate description/i }));

    await waitFor(() => {
      expect(screen.getByText('No suggestion available.')).toBeTruthy();
      expect(screen.getByText('You can continue writing your listing manually.')).toBeTruthy();
    });

    const tryAgainBtn = screen.getByRole('button', { name: /Try again/i });
    expect(tryAgainBtn.disabled).toBe(false);

    vi.spyOn(aiApi, 'generateListingDescription').mockResolvedValueOnce({
      description: 'Success on retry.',
      cached: false,
      remainingToday: 2,
      screeningIssues: []
    });

    fireEvent.click(tryAgainBtn);

    await waitFor(() => {
      expect(screen.getByDisplayValue('Success on retry.')).toBeTruthy();
    });
  });

  it('handles 403 / 401 with provider permission message', async () => {
    const forbiddenError = new Error('Forbidden');
    forbiddenError.status = 403;
    forbiddenError.code = 'ACCESS_DENIED';

    vi.spyOn(aiApi, 'generateListingDescription').mockRejectedValueOnce(forbiddenError);

    render(<ListingDescriptionPanel {...defaultProps} />);

    fireEvent.click(screen.getByRole('button', { name: /generate description/i }));

    await waitFor(() => {
      expect(screen.getByText('Permission denied')).toBeTruthy();
      expect(screen.getByText('You need a provider account to use this.')).toBeTruthy();
    });
  });

  it('closes on Escape key press or backdrop click', () => {
    render(<ListingDescriptionPanel {...defaultProps} />);

    fireEvent.keyDown(window, { key: 'Escape' });
    expect(defaultProps.onClose).toHaveBeenCalled();

    const backdrop = screen.getByTestId('listing-description-panel-backdrop');
    fireEvent.click(backdrop);
    expect(defaultProps.onClose).toHaveBeenCalledTimes(2);
  });

  it('ignores late response after panel is closed or new request starts', async () => {
    let resolveLatePromise;
    const latePromise = new Promise((resolve) => {
      resolveLatePromise = resolve;
    });
    vi.spyOn(aiApi, 'generateListingDescription').mockReturnValueOnce(latePromise);

    const { rerender } = render(<ListingDescriptionPanel {...defaultProps} />);

    fireEvent.click(screen.getByRole('button', { name: /generate description/i }));

    // User closes the panel before response arrives
    rerender(<ListingDescriptionPanel {...defaultProps} open={false} />);

    await act(async () => {
      resolveLatePromise({
        description: 'Late arrival description.',
        cached: false,
        remainingToday: 1,
        screeningIssues: []
      });
    });

    // Reopen panel
    rerender(<ListingDescriptionPanel {...defaultProps} open={true} />);

    // Should be back at initial form, not displaying the stale late response
    expect(screen.queryByDisplayValue('Late arrival description.')).toBeNull();
    expect(screen.getByDisplayValue('Emergency Pipe Leak Repair')).toBeTruthy();
  });

  it('shows muted helper text under optional key points field', () => {
    render(<ListingDescriptionPanel {...defaultProps} />);
    expect(
      screen.getByText(/add a few details \(experience, hours, areas\) for a more specific description\./i)
    ).toBeTruthy();
    expect(screen.getByLabelText(/key points to mention \(optional\)/i).hasAttribute('required')).toBe(false);
  });

  it('preserves multiline existingDescription with newlines and tabs verbatim', async () => {
    const multiline = 'Para one.\n\nPara two.\nLine three.';
    aiApi.generateListingDescription.mockResolvedValueOnce({
      description: 'Improved multiline description.',
      cached: false,
      remainingToday: 4,
      screeningIssues: [],
    });

    render(
      <ListingDescriptionPanel
        {...defaultProps}
        initialDescription={multiline}
      />
    );

    fireEvent.click(screen.getByRole('button', { name: /generate description/i }));

    await waitFor(() => {
      expect(aiApi.generateListingDescription).toHaveBeenCalledWith(
        expect.objectContaining({
          existingDescription: multiline,
        })
      );
    });

    fireEvent.click(await screen.findByRole('button', { name: /^use this text$/i }));
    expect(defaultProps.onUseDescription).toHaveBeenCalledWith(
      'Improved multiline description.',
      'Emergency Pipe Leak Repair'
    );
  });
});
