package com.gamagerecruiters.marketplace.modules.booking.domain;

import java.util.Arrays;
import java.util.List;

/**
 * Mandatory dropdown reason when a booking is cancelled or a request is withdrawn (C-09).
 * Each reason belongs to one party (the lists in the approved cancel pop-ups S06 / S16); {@link #OTHER} is
 * for both and is the only one that needs (and allows) a free-text note.
 */
public enum BookingCancelReason {
    CHANGE_OF_PLANS("Change of plans", BookingParty.CUSTOMER),
    FOUND_ANOTHER_PROVIDER("Found another provider", BookingParty.CUSTOMER),
    BOOKED_BY_MISTAKE("Booked by mistake", BookingParty.CUSTOMER),
    EMERGENCY("Emergency", BookingParty.PROVIDER),
    ILLNESS("Illness", BookingParty.PROVIDER),
    EQUIPMENT_OR_VEHICLE_PROBLEM("Equipment / vehicle problem", BookingParty.PROVIDER),
    OTHER("Other", null);

    private final String label;
    private final BookingParty party;

    BookingCancelReason(String label, BookingParty party) {
        this.label = label;
        this.party = party;
    }

    public String getLabel() {
        return label;
    }

    public boolean allowedFor(BookingParty who) {
        return party == null || party == who;
    }

    /** The dropdown for one party, in display order (Other last). */
    public static List<BookingCancelReason> forParty(BookingParty who) {
        return Arrays.stream(values()).filter(r -> r.allowedFor(who)).toList();
    }
}
