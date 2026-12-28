package com.crm.customer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.crm.customer.api.CustomerRequest;
import com.crm.customer.api.CustomerResponse;
import com.crm.customer.domain.Customer;
import com.crm.customer.domain.CustomerRepository;
import com.crm.customer.domain.Segment;
import com.crm.customer.outbox.OutboxWriter;
import com.crm.customer.service.CustomerWriter;
import com.crm.customer.service.DuplicateEmailException;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class CustomerWriterTest {

    private final CustomerRepository customers = mock(CustomerRepository.class);
    private final OutboxWriter outbox = mock(OutboxWriter.class);
    private final CustomerWriter writer = new CustomerWriter(customers, outbox);

    @BeforeEach
    void repositoryReturnsSavedEntity() {
        when(customers.saveAndFlush(any(Customer.class))).thenAnswer(call -> call.getArgument(0));
    }

    @Test
    void creationNormalizesEmailAndRecordsEvent() {
        CustomerResponse created = writer.create(
                new CustomerRequest("Atlas Conseil", "  Contact@Atlas.MA ", null, "Atlas", null));

        assertThat(created.email()).isEqualTo("contact@atlas.ma");
        assertThat(created.segment()).isEqualTo(Segment.SMB);
        verify(outbox).append(eq("customer.created"), eq(created.id()), anyLong(), eq(created));
    }

    @Test
    void duplicateEmailIsRejectedWithoutEvent() {
        when(customers.existsByEmail("contact@atlas.ma")).thenReturn(true);

        assertThatThrownBy(() -> writer.create(
                new CustomerRequest("Atlas", "contact@atlas.ma", null, null, Segment.SMB)))
                .isInstanceOf(DuplicateEmailException.class);
        verify(outbox, never()).append(any(), any(), anyLong(), any());
    }

    @Test
    void archivingTwicePublishesOnlyOnce() {
        Customer customer = Customer.create("Atlas", "contact@atlas.ma", null, null, Segment.SMB);
        UUID id = customer.getId();
        when(customers.findById(id)).thenReturn(Optional.of(customer));

        writer.archive(id);
        writer.archive(id);

        verify(outbox, times(1)).append(eq("customer.archived"), eq(id), anyLong(), any());
    }
}
