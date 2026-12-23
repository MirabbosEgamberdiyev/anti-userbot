package uz.chustpop.antiuserbot.monitoring.application.port.out;

class InMemoryMemberRepositoryContractTest extends MemberRepositoryContractTest {

    private final InMemoryMemberRepository repo = new InMemoryMemberRepository();

    @Override
    protected MemberRepository repository() {
        return repo;
    }
}
