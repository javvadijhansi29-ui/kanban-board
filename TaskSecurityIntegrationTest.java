package com.kanban;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.kanban.dto.LoginRequest;
import com.kanban.dto.SignupRequest;
import com.kanban.dto.TaskRequest;
import com.kanban.dto.TaskStatusUpdateRequest;
import com.kanban.model.ColumnStatus;
import com.kanban.repository.TaskRepository;
import com.kanban.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
public class TaskSecurityIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private TaskRepository taskRepository;

    @Autowired
    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        taskRepository.deleteAll();
        userRepository.deleteAll();
    }

    private String registerAndLogin(String username, String password) throws Exception {
        // Signup
        SignupRequest signupRequest = new SignupRequest(username, password);
        mockMvc.perform(post("/api/auth/signup")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(signupRequest)))
                .andExpect(status().isOk());

        // Login
        LoginRequest loginRequest = new LoginRequest(username, password);
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(loginRequest)))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode responseNode = objectMapper.readTree(result.getResponse().getContentAsString());
        return responseNode.get("token").asText();
    }

    @Test
    @DisplayName("Should successfully register, login, create, update, and delete tasks")
    void testTaskCrudFlow() throws Exception {
        String token = registerAndLogin("alice", "password123");
        String bearer = "Bearer " + token;

        // 1. Create task
        TaskRequest createTask = new TaskRequest("Test Task 1", "Description for Task 1", ColumnStatus.TODO);
        MvcResult createResult = mockMvc.perform(post("/api/tasks")
                .header("Authorization", bearer)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(createTask)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.title", is("Test Task 1")))
                .andExpect(jsonPath("$.columnStatus", is("todo")))
                .andReturn();

        JsonNode taskNode = objectMapper.readTree(createResult.getResponse().getContentAsString());
        long taskId = taskNode.get("id").asLong();

        // 2. Get tasks
        mockMvc.perform(get("/api/tasks")
                .header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id", is((int) taskId)));

        // 3. Patch task status to IN_PROGRESS
        TaskStatusUpdateRequest patchTask = new TaskStatusUpdateRequest(ColumnStatus.IN_PROGRESS);
        mockMvc.perform(patch("/api/tasks/" + taskId)
                .header("Authorization", bearer)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(patchTask)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.columnStatus", is("in_progress")));

        // 4. Delete task
        mockMvc.perform(delete("/api/tasks/" + taskId)
                .header("Authorization", bearer))
                .andExpect(status().isOk());

        // 5. Verify tasks empty
        mockMvc.perform(get("/api/tasks")
                .header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));
    }

    @Test
    @DisplayName("Strict Data Scoping Test: User B cannot access, update, or delete User A's tasks")
    void testStrictUserLevelDataIsolation() throws Exception {
        String tokenUserA = registerAndLogin("userA", "password123");
        String tokenUserB = registerAndLogin("userB", "password123");

        String bearerA = "Bearer " + tokenUserA;
        String bearerB = "Bearer " + tokenUserB;

        // User A creates a task
        TaskRequest createTask = new TaskRequest("User A Private Task", "Confidential Details", ColumnStatus.TODO);
        MvcResult createResult = mockMvc.perform(post("/api/tasks")
                .header("Authorization", bearerA)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(createTask)))
                .andExpect(status().isCreated())
                .andReturn();

        JsonNode taskNode = objectMapper.readTree(createResult.getResponse().getContentAsString());
        long userATaskId = taskNode.get("id").asLong();

        // 1. User B lists tasks -> should get empty array
        mockMvc.perform(get("/api/tasks")
                .header("Authorization", bearerB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));

        // 2. User B attempts to patch User A's task -> should be 404 Not Found
        TaskStatusUpdateRequest patchAttempt = new TaskStatusUpdateRequest(ColumnStatus.DONE);
        mockMvc.perform(patch("/api/tasks/" + userATaskId)
                .header("Authorization", bearerB)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(patchAttempt)))
                .andExpect(status().isNotFound());

        // 3. User B attempts to delete User A's task -> should be 404 Not Found
        mockMvc.perform(delete("/api/tasks/" + userATaskId)
                .header("Authorization", bearerB))
                .andExpect(status().isNotFound());

        // 4. Verify User A's task is still safe and intact
        mockMvc.perform(get("/api/tasks")
                .header("Authorization", bearerA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].title", is("User A Private Task")));
    }
}
