package ru.example.table_edit_service.api.dto;

import java.util.List;

public record MeResponse(String subject, List<String> scopes) {}
