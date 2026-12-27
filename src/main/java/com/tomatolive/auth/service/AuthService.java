package com.tomatolive.auth.service;

import com.tomatolive.auth.api.AuthDtos.AuthResponse;
import com.tomatolive.auth.api.AuthDtos.LoginRequest;
import com.tomatolive.auth.api.AuthDtos.RegisterRequest;
import com.tomatolive.common.exception.BadRequestException;
import com.tomatolive.common.exception.ConflictException;
import com.tomatolive.common.exception.UnauthorizedException;
import com.tomatolive.restaurant.domain.Restaurant;
import com.tomatolive.restaurant.repository.RestaurantRepository;
import com.tomatolive.rider.domain.Rider;
import com.tomatolive.rider.repository.RiderRepository;
import com.tomatolive.security.JwtService;
import com.tomatolive.user.domain.Role;
import com.tomatolive.user.domain.User;
import com.tomatolive.user.repository.UserRepository;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;

@Service
public class AuthService {

    private final UserRepository userRepository;
    private final RiderRepository riderRepository;
    private final RestaurantRepository restaurantRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;

    public AuthService(
            UserRepository userRepository,
            RiderRepository riderRepository,
            RestaurantRepository restaurantRepository,
            PasswordEncoder passwordEncoder,
            JwtService jwtService
    ) {
        this.userRepository = userRepository;
        this.riderRepository = riderRepository;
        this.restaurantRepository = restaurantRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
    }

    @Transactional
    public AuthResponse register(RegisterRequest request) {
        String normalizedEmail = request.email().trim().toLowerCase();
        if (userRepository.existsByEmailIgnoreCase(normalizedEmail)) {
            throw new ConflictException("An account with this email already exists");
        }
        if (request.role() == Role.ADMIN) {
            throw new BadRequestException("ADMIN role cannot be self-registered");
        }

        User user = userRepository.save(new User(
                normalizedEmail,
                passwordEncoder.encode(request.password()),
                request.name(),
                request.role()
        ));

        Long riderId = null;
        Long restaurantId = null;

        if (request.role() == Role.RIDER) {
            int maxCapacity = request.maxCapacity() != null ? request.maxCapacity() : 2;
            Rider rider = riderRepository.save(new Rider(user, request.vehicleType(), maxCapacity));
            riderId = rider.getId();
        } else if (request.role() == Role.RESTAURANT) {
            String restName = request.restaurantName() != null && !request.restaurantName().isBlank()
                    ? request.restaurantName()
                    : user.getName() + " Kitchen";
            String address = request.restaurantAddress() != null && !request.restaurantAddress().isBlank()
                    ? request.restaurantAddress()
                    : "Not specified";
            BigDecimal lat = request.latitude() != null ? request.latitude() : new BigDecimal("12.9716000");
            BigDecimal lng = request.longitude() != null ? request.longitude() : new BigDecimal("77.5946000");
            Restaurant restaurant = restaurantRepository.save(new Restaurant(user, restName, address, lat, lng));
            restaurantId = restaurant.getId();
        }

        JwtService.TokenResult token = jwtService.generateToken(user.getId(), user.getEmail(), user.getRole());
        return new AuthResponse(
                user.getId(),
                user.getEmail(),
                user.getName(),
                user.getRole(),
                riderId,
                restaurantId,
                token.token(),
                token.expiresAt()
        );
    }

    @Transactional(readOnly = true)
    public AuthResponse login(LoginRequest request) {
        User user = userRepository.findByEmailIgnoreCase(request.email().trim())
                .orElseThrow(() -> new UnauthorizedException("Invalid email or password"));

        if (!user.isEnabled() || !passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            throw new UnauthorizedException("Invalid email or password");
        }

        Long riderId = user.getRole() == Role.RIDER
                ? riderRepository.findByUserId(user.getId()).map(Rider::getId).orElse(null)
                : null;
        Long restaurantId = user.getRole() == Role.RESTAURANT
                ? restaurantRepository.findByOwnerId(user.getId()).map(Restaurant::getId).orElse(null)
                : null;

        JwtService.TokenResult token = jwtService.generateToken(user.getId(), user.getEmail(), user.getRole());
        return new AuthResponse(
                user.getId(),
                user.getEmail(),
                user.getName(),
                user.getRole(),
                riderId,
                restaurantId,
                token.token(),
                token.expiresAt()
        );
    }
}
