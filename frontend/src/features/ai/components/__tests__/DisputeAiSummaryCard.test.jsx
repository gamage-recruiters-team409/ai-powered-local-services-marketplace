// @vitest-environment jsdom

import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, fireEvent, waitFor, act } from '@testing-library/react';
import DisputeAiSummaryCard from '../DisputeAiSummaryCard';
import * as aiApi from '../../services/aiApi';

vi.mock('../../services/aiApi');

describe('DisputeAiSummaryCard', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    aiApi.summarizeDispute.mockReset();
  });

  it('renders default state without calling API on mount', () => {
    render(<DisputeAiSummaryCard disputeId="disp-101" otherPartyResponded={true} />);

    expect(screen.getByText('AI summary')).toBeTruthy();
    expect(screen.getByText('AI-generated · Advisory')).toBeTruthy();
    expect(screen.getByText('No summary yet.')).toBeTruthy();
    expect(
      screen.getByText('Generate a short summary of the booking, chat and evidence for this case.')
    ).toBeTruthy();
    expect(screen.getByRole('button', { name: /generate summary/i })).toBeTruthy();
    expect(
      screen.getByText('AI summaries are advisory. You make the final decision.')
    ).toBeTruthy();

    // Must never call API on mount
    expect(aiApi.summarizeDispute).not.toHaveBeenCalled();
  });

  it.each([
    ['POOR_QUALITY', 'Poor quality'],
    ['SERVICE_NOT_DELIVERED', 'Service not delivered'],
    ['NO_SHOW', 'No show'],
  ])('displays readable category chip %s -> %s', (category, expectedLabel) => {
    render(<DisputeAiSummaryCard disputeId="disp-101" category={category} />);

    expect(screen.getByTestId('dispute-category-badge')).toBeTruthy();
    expect(screen.getByText(expectedLabel)).toBeTruthy();
  });

  it('hides category chip when category is missing or unknown', () => {
    const { rerender } = render(<DisputeAiSummaryCard disputeId="disp-101" />);
    expect(screen.queryByTestId('dispute-category-badge')).toBeNull();

    rerender(<DisputeAiSummaryCard disputeId="disp-101" category="UNKNOWN_CODE" />);
    expect(screen.queryByTestId('dispute-category-badge')).toBeNull();
  });

  it('shows loading state with skeleton and aria-busy while generating', async () => {
    let resolvePromise;
    const promise = new Promise((resolve) => {
      resolvePromise = resolve;
    });
    vi.spyOn(aiApi, 'summarizeDispute').mockReturnValueOnce(promise);

    render(<DisputeAiSummaryCard disputeId="disp-101" />);

    fireEvent.click(screen.getByRole('button', { name: /generate summary/i }));

    expect(screen.getByText('Generating summary...')).toBeTruthy();
    const busyRegion = screen.getByText('Generating summary...').closest('[aria-busy="true"]');
    expect(busyRegion).toBeTruthy();

    await act(async () => {
      resolvePromise({
        disputeId: 'disp-101',
        summary: 'Summary completed.',
        generatedAt: '2026-11-28T10:42:00Z',
        cached: false,
        advisory: true,
        remainingToday: 18
      });
    });

    await waitFor(() => {
      expect(screen.getByText('Summary completed.')).toBeTruthy();
    });
  });

  it('renders summary result correctly with cache indicator, quota and regenerate button', async () => {
    vi.spyOn(aiApi, 'summarizeDispute').mockResolvedValueOnce({
      disputeId: 'disp-101',
      summary: 'Customer reports cleaning was incomplete. Provider offered a follow-up.',
      generatedAt: '2026-11-28T10:42:00Z',
      cached: true,
      advisory: true,
      remainingToday: 15
    });

    render(<DisputeAiSummaryCard disputeId="disp-101" />);

    fireEvent.click(screen.getByRole('button', { name: /generate summary/i }));

    await waitFor(() => {
      expect(
        screen.getByText('Customer reports cleaning was incomplete. Provider offered a follow-up.')
      ).toBeTruthy();
    });

    expect(screen.getByText('(From cache)')).toBeTruthy();
    expect(screen.getByText(/15 summaries left today/i)).toBeTruthy();
    expect(screen.getByRole('button', { name: /regenerate/i })).toBeTruthy();
  });

  it('handles long text with expand/collapse toggle', async () => {
    const longSummary = 'A'.repeat(300);
    vi.spyOn(aiApi, 'summarizeDispute').mockResolvedValueOnce({
      disputeId: 'disp-101',
      summary: longSummary,
      generatedAt: '2026-11-28T10:42:00Z',
      cached: false,
      advisory: true,
      remainingToday: 14
    });

    render(<DisputeAiSummaryCard disputeId="disp-101" />);

    fireEvent.click(screen.getByRole('button', { name: /generate summary/i }));

    await waitFor(() => {
      expect(screen.getByText(/Show full summary/i)).toBeTruthy();
    });

    fireEvent.click(screen.getByRole('button', { name: /Show full summary/i }));
    expect(screen.getByText(/Show less/i)).toBeTruthy();

    fireEvent.click(screen.getByRole('button', { name: /Show less/i }));
    expect(screen.getByText(/Show full summary/i)).toBeTruthy();
  });

  it('handles 429 rate limit error with countdown and disabled retry', async () => {
    const rateLimitError = new Error('Daily limit reached');
    rateLimitError.status = 429;
    rateLimitError.code = 'AI_LIMIT_REACHED';
    rateLimitError.retryAfterSeconds = 30;

    vi.spyOn(aiApi, 'summarizeDispute').mockRejectedValueOnce(rateLimitError);

    render(<DisputeAiSummaryCard disputeId="disp-101" />);

    fireEvent.click(screen.getByRole('button', { name: /generate summary/i }));

    await waitFor(() => {
      expect(screen.getByText(/Too many requests. Please wait 30s before trying again./i)).toBeTruthy();
    });

    const retryBtn = screen.getByRole('button', { name: /Wait 30s/i });
    expect(retryBtn.disabled).toBe(true);
  });

  it('handles 503 / generic error with Try again button that can be clicked', async () => {
    const error503 = new Error('Service unavailable');
    error503.status = 503;
    error503.code = 'AI_UNAVAILABLE';

    vi.spyOn(aiApi, 'summarizeDispute').mockRejectedValueOnce(error503);

    render(<DisputeAiSummaryCard disputeId="disp-101" />);

    fireEvent.click(screen.getByRole('button', { name: /generate summary/i }));

    await waitFor(() => {
      expect(
        screen.getByText('AI summary is not available right now. Please try again later.')
      ).toBeTruthy();
    });

    const retryBtn = screen.getByRole('button', { name: /Try again/i });
    expect(retryBtn.disabled).toBe(false);

    // Mock success for retry
    vi.spyOn(aiApi, 'summarizeDispute').mockResolvedValueOnce({
      disputeId: 'disp-101',
      summary: 'Recovered summary after retry.',
      generatedAt: '2026-11-28T10:45:00Z',
      cached: false,
      advisory: true,
      remainingToday: 10
    });

    fireEvent.click(retryBtn);

    await waitFor(() => {
      expect(screen.getByText('Recovered summary after retry.')).toBeTruthy();
    });
  });

  it('handles 404 dispute not found error without retry button', async () => {
    const notFoundError = new Error('Not found');
    notFoundError.status = 404;
    notFoundError.code = 'DISPUTE_NOT_FOUND';

    vi.spyOn(aiApi, 'summarizeDispute').mockRejectedValueOnce(notFoundError);

    render(<DisputeAiSummaryCard disputeId="disp-101" />);

    fireEvent.click(screen.getByRole('button', { name: /generate summary/i }));

    await waitFor(() => {
      expect(
        screen.getByText('The dispute was not found or has been removed.')
      ).toBeTruthy();
    });

    expect(screen.queryByRole('button', { name: /Try again/i })).toBeNull();
  });

  it('regenerate sends { regenerate: true }, updates summary and timestamp, and prevents a second request while in flight', async () => {
    let resolveRegenerate;
    const pendingRegenerate = new Promise((resolve) => {
      resolveRegenerate = resolve;
    });

    aiApi.summarizeDispute
      .mockResolvedValueOnce({
        disputeId: 'disp-101',
        summary: 'Overview\nCached summary text',
        generatedAt: '2026-12-01T10:00:00Z',
        cached: true,
        remainingToday: 29,
      })
      .mockReturnValueOnce(pendingRegenerate);

    render(<DisputeAiSummaryCard disputeId="disp-101" category="POOR_QUALITY" />);

    fireEvent.click(screen.getByRole('button', { name: /generate summary/i }));

    await waitFor(() => {
      expect(screen.getByText(/Cached summary text/)).toBeTruthy();
    });
    const initialArg = aiApi.summarizeDispute.mock.calls.at(-1)[1];
    expect(initialArg?.regenerate).not.toBe(true);
    expect(screen.getByText(/from cache/i)).toBeTruthy();

    const regenBtn = screen.getByRole('button', { name: /regenerate/i });
    fireEvent.click(regenBtn);
    expect(screen.getByText(/generating summary/i)).toBeTruthy();
    expect(screen.queryByRole('button', { name: /regenerate/i })).toBeNull();
    expect(aiApi.summarizeDispute).toHaveBeenLastCalledWith('disp-101', { regenerate: true });
    expect(aiApi.summarizeDispute).toHaveBeenCalledTimes(2);

    resolveRegenerate({
      disputeId: 'disp-101',
      summary: 'Overview\nFresh regenerated summary',
      generatedAt: '2026-12-03T12:00:00Z',
      cached: false,
      remainingToday: 28,
    });

    await waitFor(() => {
      expect(screen.getByText(/Fresh regenerated summary/)).toBeTruthy();
    });
  });

  it('keeps previous summary and shows error when regenerate fails with 429 AI_LIMIT_REACHED', async () => {
    aiApi.summarizeDispute
      .mockResolvedValueOnce({
        disputeId: 'disp-101',
        summary: 'Overview\nOriginal cached summary',
        generatedAt: '2026-12-01T10:00:00Z',
        cached: true,
        remainingToday: 29,
      })
      .mockRejectedValueOnce({ status: 429, code: 'AI_LIMIT_REACHED', retryAfterSeconds: 30 });

    render(<DisputeAiSummaryCard disputeId="disp-101" category="POOR_QUALITY" />);

    fireEvent.click(screen.getByRole('button', { name: /generate summary/i }));
    await waitFor(() => {
      expect(screen.getByText(/Original cached summary/)).toBeTruthy();
    });

    fireEvent.click(screen.getByRole('button', { name: /regenerate/i }));
    await waitFor(() => {
      expect(screen.getByText(/Original cached summary/)).toBeTruthy();
      expect(screen.getByText(/too many requests/i)).toBeTruthy();
    });
  });

  it('keeps previous summary and shows error when regenerate fails with 503 AI_UNAVAILABLE', async () => {
    aiApi.summarizeDispute
      .mockResolvedValueOnce({
        disputeId: 'disp-101',
        summary: 'Overview\nOriginal cached summary',
        generatedAt: '2026-12-01T10:00:00Z',
        cached: true,
        remainingToday: 29,
      })
      .mockRejectedValueOnce({ status: 503, code: 'AI_UNAVAILABLE' });

    render(<DisputeAiSummaryCard disputeId="disp-101" category="POOR_QUALITY" />);

    fireEvent.click(screen.getByRole('button', { name: /generate summary/i }));
    await waitFor(() => {
      expect(screen.getByText(/Original cached summary/)).toBeTruthy();
    });

    fireEvent.click(screen.getByRole('button', { name: /regenerate/i }));
    await waitFor(() => {
      expect(screen.getByText(/Original cached summary/)).toBeTruthy();
      expect(screen.getByText(/ai summary is not available right now\. please try again later\./i)).toBeTruthy();
    });
  });
});
