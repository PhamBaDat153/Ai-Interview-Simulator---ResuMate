package resumate.source.Repository;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import resumate.source.Model.Company;
import resumate.source.Model.CompanyStatus;

import java.util.Optional;

public interface CompanyRepository extends JpaRepository<Company, Long> {

    Optional<Company> findByOwnerId(Long ownerId);

    @EntityGraph(attributePaths = "owner")
    Page<Company> findByStatusOrderByUpdatedAtAsc(CompanyStatus status, Pageable page);

    long countByStatus(CompanyStatus status);
}
