package com.sauti.auth.application;

import com.sauti.auth.InvalidSessionException;
import com.sauti.auth.application.AuthDtos.AccountResponse;
import com.sauti.auth.application.AuthDtos.SessionResponse;
import com.sauti.auth.application.SessionService.SessionGrant;
import com.sauti.auth.domain.PlatformAdminRepository;
import com.sauti.auth.domain.User;
import com.sauti.auth.domain.UserRepository;
import com.sauti.tenant.application.WorkspaceService;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Builds what the console needs to know about the signed-in person. */
@Service
public class AccountQueries {
    private final UserRepository users;
    private final WorkspaceService workspaces;
    private final PlatformAdminPolicy bootstrapAdmins;
    private final PlatformAdminRepository platformAdmins;

    public AccountQueries(UserRepository users, WorkspaceService workspaces, PlatformAdminPolicy bootstrapAdmins,
                          PlatformAdminRepository platformAdmins) {
        this.users = users;
        this.workspaces = workspaces;
        this.bootstrapAdmins = bootstrapAdmins;
        this.platformAdmins = platformAdmins;
    }

    @Transactional(readOnly = true)
    public AccountResponse account(UUID userId) {
        return account(users.findById(userId).filter(user -> !user.isDeleted()).orElseThrow(InvalidSessionException::new));
    }

    /**
     * Includes every open workspace. The last-used workspace is reported only if the person can
     * still open it; otherwise the first one is suggested, or none.
     */
    @Transactional(readOnly = true)
    public AccountResponse account(User user) {
        var memberships = workspaces.workspacesFor(user.getId());
        var remembered = user.getLastWorkspaceId();
        var stillOpen = remembered != null
                && memberships.stream().anyMatch(view -> view.workspace().id().equals(remembered));
        var preferred = stillOpen ? remembered : memberships.isEmpty() ? null : memberships.get(0).workspace().id();
        return new AccountResponse(user.getId(), user.getEmail(), user.getDisplayName(), user.isEmailVerified(), user.hasPassword(),
                isPlatformAdmin(user), preferred, memberships);
    }

    @Transactional(readOnly = true)
    public SessionResponse session(SessionGrant grant) {
        return new SessionResponse(grant.accessToken().value(), grant.accessToken().expiresInSeconds(), account(grant.user()),
                grant.platformAdminSession());
    }

    /** The names people have set, by account; people without one are left out. */
    @Transactional(readOnly = true)
    public java.util.Map<UUID, String> displayNames(java.util.Collection<UUID> userIds) {
        if (userIds == null || userIds.isEmpty()) return java.util.Map.of();
        var names = new java.util.HashMap<UUID, String>();
        users.findAllById(new java.util.HashSet<>(userIds)).forEach(user -> {
            if (!user.isDeleted() && user.getDisplayName() != null) names.put(user.getId(), user.getDisplayName());
        });
        return names;
    }

    /** Can this person use Sauti administration (after the authenticator step)? */
    public boolean isPlatformAdmin(User user) {
        return platformAdmins.existsById(user.getId()) || bootstrapAdmins.allows(user.getEmail());
    }

    /**
     * Everyone with the platform admin role: accounts in the admin table and the configured bootstrap
     * emails. Used to send platform alerts (spending caps) to every admin.
     */
    @Transactional(readOnly = true)
    public java.util.SortedSet<String> platformAdminEmails() {
        var emails = new java.util.TreeSet<String>(bootstrapAdmins.emails());
        var ids = platformAdmins.findAll().stream().map(admin -> admin.userId()).toList();
        users.findAllById(ids).forEach(user -> {
            if (!user.isDeleted() && user.getEmail() != null) {
                emails.add(user.getEmail().trim().toLowerCase(java.util.Locale.ROOT));
            }
        });
        return emails;
    }

    /** The name used in account emails: the person's first workspace, or their email. */
    @Transactional(readOnly = true)
    public String displayName(User user) {
        return workspaces.workspacesFor(user.getId()).stream()
                .findFirst()
                .map(view -> view.workspace().businessName())
                .orElse(user.getEmail());
    }
}
