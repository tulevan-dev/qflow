package com.qflow.identity.application.usecase.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.qflow.identity.application.result.OrganizerProfilePage;
import com.qflow.identity.domain.organizer.OrganizerProfile;
import com.qflow.identity.domain.organizer.OrganizerProfileRepository;
import com.qflow.identity.domain.organizer.OrganizerStatus;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class ListOrganizerProfilesUseCaseTest {

    private final OrganizerProfileRepository profiles = mock(OrganizerProfileRepository.class);
    private final ListOrganizerProfilesUseCase useCase = new ListOrganizerProfilesUseCase(profiles);

    @Test
    void requestsOneExtraRow() {
        when(profiles.findByStatus(OrganizerStatus.PENDING, 40L, 21)).thenReturn(List.of());

        OrganizerProfilePage page = useCase.list(OrganizerStatus.PENDING, 2, 20);

        verify(profiles).findByStatus(OrganizerStatus.PENDING, 40L, 21);
        assertThat(page.page()).isEqualTo(2);
        assertThat(page.size()).isEqualTo(20);
        assertThat(page.items()).isEmpty();
        assertThat(page.hasNext()).isFalse();
    }

    @Test
    void trimsExtraRow() {
        List<OrganizerProfile> twentyOne =
                IntStream.range(0, 21)
                        .mapToObj(i -> OrganizerProfile.submit(UUID.randomUUID(), "Org " + i))
                        .toList();
        when(profiles.findByStatus(OrganizerStatus.PENDING, 0L, 21)).thenReturn(twentyOne);

        OrganizerProfilePage hasMore = useCase.list(OrganizerStatus.PENDING, 0, 20);

        assertThat(hasMore.items()).hasSize(20).containsExactlyElementsOf(twentyOne.subList(0, 20));
        assertThat(hasMore.hasNext()).isTrue();

        List<OrganizerProfile> twenty = twentyOne.subList(0, 20);
        when(profiles.findByStatus(OrganizerStatus.PENDING, 0L, 21)).thenReturn(twenty);

        OrganizerProfilePage exact = useCase.list(OrganizerStatus.PENDING, 0, 20);

        assertThat(exact.items()).hasSize(20).containsExactlyElementsOf(twenty);
        assertThat(exact.hasNext()).isFalse();
    }

    @Test
    void computesOffsetAsLong() {
        when(profiles.findByStatus(OrganizerStatus.PENDING, 214_748_364_700L, 101))
                .thenReturn(List.of());

        OrganizerProfilePage page = useCase.list(OrganizerStatus.PENDING, Integer.MAX_VALUE, 100);

        verify(profiles).findByStatus(OrganizerStatus.PENDING, 214_748_364_700L, 101);
        assertThat(page.items()).isEmpty();
        assertThat(page.hasNext()).isFalse();
    }
}
