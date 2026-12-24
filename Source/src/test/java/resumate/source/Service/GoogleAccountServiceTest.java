package resumate.source.Service;

import resumate.source.Repository.AccountTokenRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import resumate.source.Model.Role;
import resumate.source.Model.RoleName;
import resumate.source.Model.UserAccount;
import resumate.source.Repository.RoleRepository;
import resumate.source.Repository.UserAccountRepository;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class GoogleAccountServiceTest {

    private final UserAccountRepository users = mock(UserAccountRepository.class);
    private final AccountTokenRepository tokens = mock(AccountTokenRepository.class);
    private final RoleRepository roles = mock(RoleRepository.class);
    private final GoogleAccountService service = new GoogleAccountService(users, tokens, roles);

    @BeforeEach
    void userRoleExists() {
        when(roles.findByName(RoleName.USER)).thenReturn(Optional.of(new Role(RoleName.USER)));
    }

    private OidcUser googleUser(Boolean emailVerified) {
        OidcUser user = mock(OidcUser.class);
        when(user.getSubject()).thenReturn("sub-1");
        when(user.getEmail()).thenReturn("An@Gmail.com");
        when(user.getEmailVerified()).thenReturn(emailVerified);
        when(user.getFullName()).thenReturn("Nguyễn An");
        return user;
    }

    @Test
    void firstLoginCreatesAccountWithoutPassword() {
        when(users.saveAndFlush(any())).thenAnswer(call -> call.getArgument(0));

        UserAccount account = service.findOrCreate(googleUser(true));

        assertThat(account.getEmail()).isEqualTo("an@gmail.com");
        assertThat(account.getDisplayName()).isEqualTo("Nguyễn An");
        assertThat(account.getGoogleSubject()).isEqualTo("sub-1");
        assertThat(account.getPasswordHash()).isNull();
        assertThat(account.getRoles()).extracting(Role::getName).containsExactly(RoleName.USER);
    }

    @Test
    void lockedAccountCannotLogInWithGoogle() {
        UserAccount locked = new UserAccount();
        locked.setLocked(true);
        when(users.findByGoogleSubject("sub-1")).thenReturn(Optional.of(locked));

        assertThatThrownBy(() -> service.findOrCreate(googleUser(true)))
                .isInstanceOfSatisfying(OAuth2AuthenticationException.class, exception ->
                        assertThat(exception.getError().getErrorCode()).isEqualTo(GoogleAccountService.ACCOUNT_LOCKED));
    }

    @Test
    void returningUserIsFoundByGoogleSubject() {
        UserAccount existing = new UserAccount();
        when(users.findByGoogleSubject("sub-1")).thenReturn(Optional.of(existing));

        assertThat(service.findOrCreate(googleUser(true))).isSameAs(existing);
        verify(users, never()).saveAndFlush(any());
    }

    private UserAccount passwordAccount(boolean emailVerified) {
        UserAccount account = new UserAccount();
        account.setId(7L);
        account.setEmail("an@gmail.com");
        account.setDisplayName("Tên đã nhập");
        account.setPasswordHash("hash");
        account.setEmailVerified(emailVerified);
        when(users.findByEmail("an@gmail.com")).thenReturn(Optional.of(account));
        when(users.saveAndFlush(any())).thenAnswer(call -> call.getArgument(0));
        return account;
    }

    @Test
    void verifiedPasswordAccountIsLinkedAndKeepsItsPassword() {
        UserAccount account = passwordAccount(true);

        assertThat(service.findOrCreate(googleUser(true))).isSameAs(account);
        assertThat(account.getGoogleSubject()).isEqualTo("sub-1");
        assertThat(account.getPasswordHash()).isEqualTo("hash");
        assertThat(account.getDisplayName()).isEqualTo("Tên đã nhập");
    }

    @Test
    void passwordChosenBeforeEmailWasVerifiedIsDiscarded() {
        UserAccount account = passwordAccount(false);

        service.findOrCreate(googleUser(true));

        assertThat(account.getPasswordHash()).isNull();
        assertThat(account.isEmailVerified()).isTrue();
        assertThat(account.getDisplayName()).isEqualTo("Nguyễn An");
        verify(tokens).removeAllOf(7L);
    }

    @Test
    void unverifiedGoogleEmailOrEmailOfAnotherGoogleAccountIsRejected() {
        assertThatThrownBy(() -> service.findOrCreate(googleUser(false)))
                .isInstanceOf(OAuth2AuthenticationException.class);

        passwordAccount(true).setGoogleSubject("sub-khac");
        assertThatThrownBy(() -> service.findOrCreate(googleUser(true)))
                .isInstanceOfSatisfying(OAuth2AuthenticationException.class, exception ->
                        assertThat(exception.getError().getErrorCode()).isEqualTo(GoogleAccountService.EMAIL_TAKEN));
        verify(users, never()).saveAndFlush(any());
    }
}
