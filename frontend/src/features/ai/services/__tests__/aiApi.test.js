import { describe, it, expect, vi, beforeEach } from 'vitest';
import apiClient from '../../../../shared/services/apiClient';
import { summarizeDispute, generateListingDescription } from '../aiApi';

vi.mock('../../../../shared/services/apiClient', () => ({
  default: {
    post: vi.fn()
  }
}));

describe('aiApi', () => {
  beforeEach(() => {
    vi.clearAllMocks();
  });

  describe('summarizeDispute', () => {
    it('throws an error if disputeId is missing', async () => {
      await expect(summarizeDispute()).rejects.toThrow('disputeId is required');
      await expect(summarizeDispute('')).rejects.toThrow('disputeId is required');
    });

    it('calls apiClient.post with the correct endpoint and returns data', async () => {
      const mockResponse = {
        data: {
          disputeId: 'disp-123',
          summary: 'Case summary details.',
          generatedAt: '2026-11-28T10:30:00Z',
          cached: false,
          advisory: true,
          remainingToday: 19
        }
      };

      apiClient.post.mockResolvedValueOnce(mockResponse);

      const result = await summarizeDispute('disp-123');

      expect(apiClient.post).toHaveBeenCalledWith('/ai/disputes/disp-123/summary', undefined, { timeout: 75000 });
      expect(result).toEqual(mockResponse.data);
    });

    it('properly encodes disputeId with special characters', async () => {
      apiClient.post.mockResolvedValueOnce({ data: { disputeId: 'disp 123' } });

      await summarizeDispute('disp 123');

      expect(apiClient.post).toHaveBeenCalledWith('/ai/disputes/disp%20123/summary', undefined, { timeout: 75000 });
    });

    it('propagates apiClient errors without modification', async () => {
      const apiError = new Error('Limit reached');
      apiError.status = 429;
      apiError.code = 'AI_LIMIT_REACHED';
      apiError.retryAfterSeconds = 45;

      apiClient.post.mockRejectedValueOnce(apiError);

      await expect(summarizeDispute('disp-123')).rejects.toMatchObject({
        status: 429,
        code: 'AI_LIMIT_REACHED',
        retryAfterSeconds: 45
      });
    });

    it('sends no body when regenerate is false and sends { regenerate: true } when regenerate is true', async () => {
      apiClient.post.mockResolvedValue({ data: { summary: 'ok' } });

      await summarizeDispute('disp-123', { regenerate: false });
      expect(apiClient.post).toHaveBeenLastCalledWith('/ai/disputes/disp-123/summary', undefined, { timeout: 75000 });

      await summarizeDispute('disp-123', { regenerate: true });
      expect(apiClient.post).toHaveBeenLastCalledWith('/ai/disputes/disp-123/summary', { regenerate: true }, { timeout: 75000 });
    });
  });

  describe('generateListingDescription', () => {
    it('throws an error if payload or title is missing or blank', async () => {
      await expect(generateListingDescription()).rejects.toThrow('title is required');
      await expect(generateListingDescription({})).rejects.toThrow('title is required');
      await expect(generateListingDescription({ title: '   ' })).rejects.toThrow('title is required');
    });

    it('calls apiClient.post with /ai/listings/description and returns data', async () => {
      const payload = {
        title: 'AC Servicing and Repair',
        categoryName: 'Appliance Repair',
        keyPoints: 'Quick service, Colombo',
        tone: 'PROFESSIONAL',
        length: 'MEDIUM',
        regenerate: false
      };

      const mockResponse = {
        data: {
          description: 'Reliable and comprehensive air conditioning repair...',
          generatedAt: '2026-11-29T10:00:00Z',
          cached: false,
          remainingToday: 4,
          advisory: true,
          screeningIssues: []
        }
      };

      apiClient.post.mockResolvedValueOnce(mockResponse);

      const result = await generateListingDescription(payload);

      expect(apiClient.post).toHaveBeenCalledWith('/ai/listings/description', payload, { timeout: 75000 });
      expect(result).toEqual(mockResponse.data);
    });

    it('propagates apiClient errors with status, code, and retryAfterSeconds', async () => {
      const apiError = new Error('Daily limit reached');
      apiError.status = 429;
      apiError.code = 'AI_LIMIT_REACHED';
      apiError.retryAfterSeconds = 60;

      apiClient.post.mockRejectedValueOnce(apiError);

      await expect(generateListingDescription({ title: 'Valid Title' })).rejects.toMatchObject({
        status: 429,
        code: 'AI_LIMIT_REACHED',
        retryAfterSeconds: 60
      });
    });
  });
});
