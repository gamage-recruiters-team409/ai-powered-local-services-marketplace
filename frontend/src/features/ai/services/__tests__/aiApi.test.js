import { describe, it, expect, vi, beforeEach } from 'vitest';
import apiClient from '../../../../shared/services/apiClient';
import { summarizeDispute } from '../aiApi';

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

      expect(apiClient.post).toHaveBeenCalledWith('/ai/disputes/disp-123/summary');
      expect(result).toEqual(mockResponse.data);
    });

    it('properly encodes disputeId with special characters', async () => {
      apiClient.post.mockResolvedValueOnce({ data: { disputeId: 'disp 123' } });

      await summarizeDispute('disp 123');

      expect(apiClient.post).toHaveBeenCalledWith('/ai/disputes/disp%20123/summary');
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
  });
});
