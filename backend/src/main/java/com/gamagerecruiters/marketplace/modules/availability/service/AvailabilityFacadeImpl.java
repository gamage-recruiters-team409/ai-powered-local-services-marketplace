package com.gamagerecruiters.marketplace.modules.availability.service;

import java.time.LocalDate;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Service;

import com.gamagerecruiters.marketplace.modules.availability.domain.BlockedDate;
import com.gamagerecruiters.marketplace.modules.availability.dto.AvailabilityResponse;
import com.gamagerecruiters.marketplace.modules.availability.dto.BlockedDateResponse;
import com.gamagerecruiters.marketplace.modules.availability.dto.CreateBlockedDateRequest;
import com.gamagerecruiters.marketplace.modules.availability.dto.ProviderSchedule;
import com.gamagerecruiters.marketplace.modules.availability.repository.BlockedDateRepository;

@Service
public class AvailabilityFacadeImpl implements AvailabilityFacade {

    private final AvailabilityService availabilityService;
    private final BlockedDateRepository blockedDateRepository;

    public AvailabilityFacadeImpl(AvailabilityService availabilityService,
                                  BlockedDateRepository blockedDateRepository) {
        this.availabilityService = availabilityService;
        this.blockedDateRepository = blockedDateRepository;
    }

    @Override
    public ProviderSchedule getSchedule(String providerId) {
        AvailabilityResponse availability = availabilityService.getAvailability(providerId);
        return new ProviderSchedule(availability.providerId(), availability.weeklyHours(),
                availability.bufferMinutes());
    }

    @Override
    public Map<String, ProviderSchedule> getSchedules(Collection<String> providerIds) {
        if (providerIds == null || providerIds.isEmpty()) {
            return Map.of();
        }
        Map<String, ProviderSchedule> result = new LinkedHashMap<>();
        for (Map.Entry<String, AvailabilityResponse> entry
                : availabilityService.getAvailabilities(providerIds).entrySet()) {
            AvailabilityResponse availability = entry.getValue();
            result.put(entry.getKey(), new ProviderSchedule(availability.providerId(),
                    availability.weeklyHours(), availability.bufferMinutes()));
        }
        return result;
    }

    @Override
    public boolean isDateBlocked(String providerId, LocalDate date) {
        return blockedDateRepository.existsByProviderIdAndDate(providerId, date.toString());
    }

    @Override
    public Map<String, Set<LocalDate>> getBlockedDates(Collection<String> providerIds, LocalDate from, LocalDate to) {
        if (providerIds == null || providerIds.isEmpty() || from == null || to == null) {
            return Map.of();
        }
        Set<String> ids = new LinkedHashSet<>();
        for (String providerId : providerIds) {
            if (providerId != null && !providerId.isBlank()) {
                ids.add(providerId.trim());
            }
        }
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<String, Set<LocalDate>> result = new LinkedHashMap<>();
        for (BlockedDate blockedDate : blockedDateRepository.findInRange(ids, from.toString(), to.toString())) {
            if (blockedDate.getProviderId() == null || blockedDate.getDate() == null) {
                continue;
            }
            try {
                result.computeIfAbsent(blockedDate.getProviderId(), ignored -> new LinkedHashSet<>())
                        .add(LocalDate.parse(blockedDate.getDate()));
            } catch (RuntimeException ignored) {
                // A malformed stored date is ignored; it must not break search.
            }
        }
        return result;
    }

    @Override
    public BlockedDateResponse createBlockedDate(String providerId, CreateBlockedDateRequest request) {
        return availabilityService.createBlockedDate(providerId, request);
    }

    @Override
    public List<BlockedDateResponse> getBlockedDates(String providerId, LocalDate from, LocalDate to) {
        return availabilityService.getBlockedDates(providerId, from.toString(), to.toString());
    }
}
