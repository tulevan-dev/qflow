package com.qflow.identity.application.usecase.admin;

import com.qflow.identity.domain.user.User;

record CommittedUserChange(User before, User after, int revokedSessions) {

    boolean changed() {
        return before != after;
    }
}
