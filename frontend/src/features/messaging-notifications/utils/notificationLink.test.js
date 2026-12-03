import { describe, expect, it } from 'vitest';

import { getNotificationTarget } from './notificationLink';

describe('getNotificationTarget', () => {
  it('routes customer message notifications to the URL-encoded booking conversation', () => {
    expect(getNotificationTarget({ type: 'NEW_MESSAGE', bookingId: 'booking/a b' }))
      .toBe('/customer/messages/booking%2Fa%20b');
  });

  it('routes customer payment and refund notifications to payments', () => {
    expect(getNotificationTarget({ type: 'PAYMENT_SUCCESSFUL', bookingId: 'booking-1' }))
      .toBe('/customer/account/payments');
    expect(getNotificationTarget({ type: 'REFUND_PROCESSED' })).toBe('/customer/account/payments');
  });

  it('routes other customer booking notifications to bookings and other notices to notifications', () => {
    expect(getNotificationTarget({ type: 'BOOKING_CONFIRMED', bookingId: 'booking-1' }))
      .toBe('/customer/bookings');
    expect(getNotificationTarget({ type: 'ACCOUNT_WARNING' })).toBe('/customer/notifications');
  });

  it('routes provider messages to the booking conversation and other notices to provider notifications', () => {
    expect(getNotificationTarget({ type: 'NEW_MESSAGE', bookingId: 'booking/a b' }, 'PROVIDER'))
      .toBe('/provider/messages/booking%2Fa%20b');
    expect(getNotificationTarget({ type: 'PAYMENT_SUCCESSFUL', bookingId: 'booking-1' }, 'PROVIDER'))
      .toBe('/provider/notifications');
  });

  it('handles null notifications and messages without booking ids or conversation ids', () => {
    expect(getNotificationTarget(null)).toBe('/customer/notifications');
    expect(getNotificationTarget({ type: 'NEW_MESSAGE' })).toBe('/customer/notifications');
  });

  it('routes pre-booking NEW_MESSAGE notifications using data.conversationId', () => {
    expect(getNotificationTarget({ type: 'NEW_MESSAGE', data: { conversationId: 'conv-77' } }))
      .toBe('/customer/messages/conversations/conv-77');
    expect(getNotificationTarget({ type: 'NEW_MESSAGE', data: { conversationId: 'conv-77' } }, 'PROVIDER'))
      .toBe('/provider/messages/conversations/conv-77');
  });
});
