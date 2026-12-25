package com.example.backend.service;

import com.example.backend.dto.UserDTO;
import com.example.backend.model.User;
import com.example.backend.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class UserServiceTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private PasswordEncoder passwordEncoder;

    @InjectMocks
    private UserService userService;

    @Test
    void registerNewUser_SavesEncodedPasswordNotRawOne() {
        UserDTO userDTO = new UserDTO();
        userDTO.setFirstName("John");
        userDTO.setLastName("Doe");
        userDTO.setEmail("john@example.com");
        userDTO.setPassword("raw-secret");
        when(passwordEncoder.encode("raw-secret")).thenReturn("encoded-hash");

        userService.registerNewUser(userDTO);

        ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(saved.capture());
        assertEquals("encoded-hash", saved.getValue().getPassword());
        assertEquals("John", saved.getValue().getFirstName());
        assertEquals("Doe", saved.getValue().getLastName());
        assertEquals("john@example.com", saved.getValue().getEmail());
    }

    @Test
    void checkPassword_MatchingHash_ReturnsTrue() {
        User user = new User("Alice", "Wonder", "alice@example.com", "encoded-hash");
        when(passwordEncoder.matches("raw-secret", "encoded-hash")).thenReturn(true);

        assertTrue(userService.checkPassword(user, "raw-secret"));
    }

    @Test
    void checkPassword_RawEqualsStoredButEncoderRejects_ReturnsFalse() {
        User user = new User("Bob", "Builder", "bob@example.com", "same-string");
        when(passwordEncoder.matches("same-string", "same-string")).thenReturn(false);

        assertFalse(userService.checkPassword(user, "same-string"));
    }
}
