package ru.example.table_edit_service.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.List;

public record CreateTableRequest(@NotBlank @Size(max = 200) String name, @Positive int rows,
                                 @NotEmpty List<@NotBlank @Size(max = 64) String> columns) {}
