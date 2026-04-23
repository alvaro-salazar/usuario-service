package com.denkitronik.usuarioservice.controllers;

import com.denkitronik.usuarioservice.dto.ActualizarUsuarioDto;
import com.denkitronik.usuarioservice.dto.CrearUsuarioDto;
import com.denkitronik.usuarioservice.dto.PaginaDto;
import com.denkitronik.usuarioservice.dto.UsuarioDto;
import jakarta.validation.Valid;
import jakarta.ws.rs.core.Response;
import org.keycloak.admin.client.resource.RealmResource;
import org.keycloak.admin.client.resource.UserResource;
import org.keycloak.representations.idm.CredentialRepresentation;
import org.keycloak.representations.idm.RoleRepresentation;
import org.keycloak.representations.idm.UserRepresentation;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.Collections;
import java.util.List;
import java.util.Map;

@CrossOrigin(origins = {"http://localhost:4200"})
@RestController
@RequestMapping("/api/${api.version}/usuario-service")
@PreAuthorize("hasRole('ADMIN')")
public class UsuarioRestController {

    private final RealmResource realmResource;

    public UsuarioRestController(RealmResource realmResource) {
        this.realmResource = realmResource;
    }

    @GetMapping("/usuarios")
    public PaginaDto listar(
            @RequestParam(defaultValue = "0")  int page,
            @RequestParam(defaultValue = "10") int size) {
        int first = page * size;
        List<UsuarioDto> usuarios = realmResource.users().list(first, size)
                .stream().map(this::toDto).toList();
        int total = realmResource.users().count();
        return new PaginaDto(usuarios, total, page, size);
    }

    @GetMapping("/usuarios/{id}")
    public ResponseEntity<?> obtener(@PathVariable String id) {
        try {
            UserRepresentation user = realmResource.users().get(id).toRepresentation();
            return ResponseEntity.ok(toDto(user));
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("mensaje", "Usuario no encontrado: " + id));
        }
    }

    @PostMapping("/usuarios")
    public ResponseEntity<?> crear(@Valid @RequestBody CrearUsuarioDto dto) {
        // 1. Construir representación de usuario
        UserRepresentation user = new UserRepresentation();
        user.setUsername(dto.username());
        user.setEmail(dto.email());
        user.setFirstName(dto.firstName());
        user.setLastName(dto.lastName());
        user.setEnabled(true);
        user.setEmailVerified(true);

        // 2. Crear en Keycloak
        try (Response response = realmResource.users().create(user)) {
            if (response.getStatus() == 409) {
                return ResponseEntity.status(HttpStatus.CONFLICT)
                        .body(Map.of("mensaje", "El username ya existe"));
            }
            if (response.getStatus() != 201) {
                return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                        .body(Map.of("mensaje", "Error al crear usuario: " + response.getStatus()));
            }
            // Extraer el ID del header Location: .../users/{id}
            String location = response.getHeaderString("Location");
            String userId = location.substring(location.lastIndexOf('/') + 1);

            // 3. Establecer contraseña
            CredentialRepresentation cred = new CredentialRepresentation();
            cred.setType(CredentialRepresentation.PASSWORD);
            cred.setValue(dto.password());
            cred.setTemporary(false);
            realmResource.users().get(userId).resetPassword(cred);

            // 4. Asignar rol
            asignarRol(userId, dto.rol());

            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(Map.of("mensaje", "Usuario creado", "id", userId));
        }
    }

    @PutMapping("/usuarios/{id}")
    public ResponseEntity<?> actualizar(@PathVariable String id,
                                        @Valid @RequestBody ActualizarUsuarioDto dto) {
        try {
            UserResource userResource = realmResource.users().get(id);
            UserRepresentation user = userResource.toRepresentation();

            user.setEmail(dto.email());
            user.setFirstName(dto.firstName());
            user.setLastName(dto.lastName());
            user.setEnabled(dto.enabled());
            userResource.update(user);

            // Actualizar rol: quitar roles actuales y asignar el nuevo
            String rolActual = obtenerRolPrincipal(id);
            if (!rolActual.equals(dto.rol())) {
                if (!rolActual.isEmpty()) {
                    RoleRepresentation rolAnterior = realmResource.roles().get(rolActual).toRepresentation();
                    userResource.roles().realmLevel().remove(List.of(rolAnterior));
                }
                asignarRol(id, dto.rol());
            }

            return ResponseEntity.ok(Map.of("mensaje", "Usuario actualizado"));
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("mensaje", "Usuario no encontrado: " + id));
        }
    }

    @DeleteMapping("/usuarios/{id}")
    public ResponseEntity<?> eliminar(@PathVariable String id) {
        try {
            realmResource.users().get(id).remove();
            return ResponseEntity.ok(Map.of("mensaje", "Usuario eliminado"));
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("mensaje", "Usuario no encontrado: " + id));
        }
    }

    // ── Helpers ──────────────────────────────────────────────────────────────

    private void asignarRol(String userId, String rolNombre) {
        RoleRepresentation rol = realmResource.roles().get(rolNombre).toRepresentation();
        realmResource.users().get(userId).roles().realmLevel()
                .add(Collections.singletonList(rol));
    }

    private String obtenerRolPrincipal(String userId) {
        return realmResource.users().get(userId).roles().realmLevel().listEffective()
                .stream()
                .map(RoleRepresentation::getName)
                .filter(r -> r.equals("USER") || r.equals("ADMIN"))
                .findFirst()
                .orElse("");
    }

    private UsuarioDto toDto(UserRepresentation user) {
        List<String> roles = obtenerRoles(user.getId());
        return new UsuarioDto(
                user.getId(),
                user.getUsername(),
                user.getEmail(),
                user.getFirstName(),
                user.getLastName(),
                Boolean.TRUE.equals(user.isEnabled()),
                roles
        );
    }

    private List<String> obtenerRoles(String userId) {
        if (userId == null) return List.of();
        return realmResource.users().get(userId).roles().realmLevel().listEffective()
                .stream()
                .map(RoleRepresentation::getName)
                .filter(r -> r.equals("USER") || r.equals("ADMIN"))
                .toList();
    }
}
