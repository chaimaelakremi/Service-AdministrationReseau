package com.crm.opportunity.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Expose la version qui a répondu, pour rendre la répartition du trafic visible. */
@Component
public class VersionHeaderFilter extends OncePerRequestFilter {

    private final String version;

    public VersionHeaderFilter(@Value("${crm.version}") String version) {
        this.version = version;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        response.setHeader("X-Service-Version", version);
        chain.doFilter(request, response);
    }
}
