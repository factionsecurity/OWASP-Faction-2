package com.faction.clientportal.audit;

import jakarta.persistence.EntityManagerFactory;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.event.service.spi.EventListenerRegistry;
import org.hibernate.event.spi.EventType;
import org.springframework.context.annotation.Configuration;

/** Hooks {@link ActivityEntityListener} into Hibernate's insert, update and delete events. */
@Configuration
class ActivityHibernateConfig {

    ActivityHibernateConfig(EntityManagerFactory entityManagerFactory, ActivityEntityListener listener) {
        EventListenerRegistry events = entityManagerFactory.unwrap(SessionFactoryImplementor.class)
                .getServiceRegistry().getService(EventListenerRegistry.class);
        events.appendListeners(EventType.POST_INSERT, listener);
        events.appendListeners(EventType.POST_UPDATE, listener);
        events.appendListeners(EventType.POST_DELETE, listener);
    }
}
