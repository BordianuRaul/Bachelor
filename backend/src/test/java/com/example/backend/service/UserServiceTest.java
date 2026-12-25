package com.example.backend.service;

import com.example.backend.dto.UserDTO;
import com.example.backend.model.User;
import com.example.backend.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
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
    void registerNewUser_RawPassword_SavesEncodedHash() {
        UserDTO userDTO = new UserDTO();
        userDTO.setFirstName("John");
        userDTO.setLastName("Doe");
        userDTO.setEmail("john@example.com");
        userDTO.setPassword("raw-secret");
        when(passwordEncoder.encode("raw-secret")).thenReturn("encoded-hash");
        // Read the fields when save() is called: a captor only keeps a reference, so it
        // would miss the password being changed on the entity after it was saved.
        String[] savedAtCallTime = new String[4];
        when(userRepository.save(any(User.class))).thenAnswer(invocation -> {
            User saved = invocation.getArgument(0);
            savedAtCallTime[0] = saved.getPassword();
            savedAtCallTime[1] = saved.getFirstName();
            savedAtCallTime[2] = saved.getLastName();
            savedAtCallTime[3] = saved.getEmail();
            return saved;
        });

        userService.registerNewUser(userDTO);

        verify(userRepository).save(any(User.class));
        assertEquals("encoded-hash", savedAtCallTime[0]);
        assertEquals("John", savedAtCallTime[1]);
        assertEquals("Doe", savedAtCallTime[2]);
        assertEquals("john@example.com", savedAtCallTime[3]);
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
