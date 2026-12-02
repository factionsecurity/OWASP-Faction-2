package com.faction.clientportal.audit;

import com.faction.clientportal.config.TestContainersConfig;
import com.faction.clientportal.model.LoginOption;
import com.faction.clientportal.model.Permission;
import com.faction.clientportal.model.Role;
import com.faction.clientportal.model.User;
import com.faction.clientportal.repository.RoleRepository;
import com.faction.clientportal.repository.UserRepository;
import com.faction.clientportal.service.JwtService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The single "keep logs for N days" setting that every log purge reads. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class LogRetentionApiTest extends TestContainersConfig {

    private static final String URL = "/api/v1/admin/logs/retention";

    @Autowired private MockMvc mockMvc;
    @Autowired private LogRetentionConfigRepository repository;
    @Autowired private LogRetentionService service;
    @Autowired private UserRepository userRepository;
    @Autowired private RoleRepository roleRepository;
    @Autowired private JwtService jwtService;

    private String readerToken;
    private String adminToken;

    @BeforeEach
    void setUp() {
        repository.deleteAll();
        userRepository.deleteAll();
        roleRepository.deleteAll();
        readerToken = tokenFor("reader", Permission.AUDIT_LOGS_READ.getPermission());
        adminToken = tokenFor("admin", Permission.AUDIT_LOGS_READ.getPermission(),
                Permission.CONFIG_WRITE.getPermission());
    }

    @Test
    void defaultsToThirtyDays() throws Exception {
        mockMvc.perform(get(URL).header("Authorization", "Bearer " + readerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.days").value(30))
                .andExpect(jsonPath("$.data.minDays").value(1))
                .andExpect(jsonPath("$.data.maxDays").value(3650));
    }

    @Test
    void adminChangesIt() throws Exception {
        putDays(adminToken, 365).andExpect(status().isOk()).andExpect(jsonPath("$.data.days").value(365));
        mockMvc.perform(get(URL).header("Authorization", "Bearer " + readerToken))
                .andExpect(jsonPath("$.data.days").value(365));
    }

    @Test
    void rejectsOutOfRange() throws Exception {
        putDays(adminToken, 0).andExpect(status().isBadRequest());
        putDays(adminToken, 3651).andExpect(status().isBadRequest());
        mockMvc.perform(get(URL).header("Authorization", "Bearer " + readerToken))
                .andExpect(jsonPath("$.data.days").value(30));
    }

    @Test
    void readerCannotChangeIt() throws Exception {
        putDays(readerToken, 365).andExpect(status().isForbidden());
        assertThat(service.getDays()).isEqualTo(30);
    }

    @Test
    void cutoffFollowsTheSetting() {
        service.setDays(10);
        LocalDateTime expected = LocalDateTime.now(ZoneOffset.UTC).minusDays(10);
        assertThat(Duration.between(service.cutoff(), expected).abs()).isLessThan(Duration.ofMinutes(1));
    }

    private org.springframework.test.web.servlet.ResultActions putDays(String token, int days) throws Exception {
        return mockMvc.perform(put(URL).header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"days\":" + days + "}"));
    }

    private String tokenFor(String username, String... authorities) {
        Role role = roleRepository.save(Role.builder()
                .name(username + "-role").permissions(List.of(authorities)).build());
        User user = userRepository.save(User.builder()
                .username(username).firstName("T").lastName("U").email(username + "@test.com")
                .password("x").loginOption(LoginOption.NATIVE).roleIds(List.of(role.getId()))
                .isInternal(true).createdAt(LocalDateTime.now()).failedLoginAttempts(0).build());
        return jwtService.generateToken(user.getUsername(),
                java.util.Arrays.stream(authorities).map(SimpleGrantedAuthority::new).toList());
    }
}
