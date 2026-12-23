package uz.chustpop.antiuserbot.monitoring.adapter.out.persistence;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import uz.chustpop.antiuserbot.PostgresTestcontainersConfig;
import uz.chustpop.antiuserbot.monitoring.application.port.out.MemberRepository;
import uz.chustpop.antiuserbot.monitoring.application.port.out.MemberRepositoryContractTest;

@SpringBootTest
@Import(PostgresTestcontainersConfig.class)
@ActiveProfiles("test")
class PostgresMemberRepositoryContractIT extends MemberRepositoryContractTest {

    @Autowired private MemberRepository repository;

    @Override
    protected MemberRepository repository() {
        return repository;
    }
}
