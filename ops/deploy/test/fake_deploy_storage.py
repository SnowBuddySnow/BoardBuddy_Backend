"""Model disk headroom and the Docker resources used by deployment tests."""
import os
import signal
from pathlib import Path

REPOSITORY = 'ghcr.io/snowbuddysnow/boardbuddy-backend'


def release_ref(letter):
    return f'{REPOSITORY}:stg-{letter * 40}'


def handle_storage(command, args, state, previous_id, finish, event):
    scenario = state['scenario']
    if command == 'df':
        assert args[:-1] == ['-Pk', '--'], args
        assert args[-1] in ('/var/lib/docker', os.environ['DEPLOY_DIR']), args
        low = ((scenario == 'disk_full_docker' and args[-1] == '/var/lib/docker')
               or (scenario == 'disk_full_deploy' and args[-1] == os.environ['DEPLOY_DIR'])
               or (scenario == 'disk_recovers' and not state.get('removed_image_tags'))
               or (scenario == 'pull_consumes_space' and 'image_pulled' in state['events']))
        available = 0 if low else 4 * 1024 * 1024
        finish(f'Filesystem 1024-blocks Used Available Capacity Mounted on\n'
               f'/dev/test 9000000 0 {available} 0% {args[-1]}')
    if command != 'docker':
        return
    if args[0] == 'info':
        assert args == ['info', '--format', '{{.DockerRootDir}}']
        finish('/var/lib/docker')
    if args[0] == 'version':
        assert args == ['version', '--format', '{{.Client.APIVersion}} {{.Server.APIVersion}}']
        finish('1.41 1.51' if scenario == 'old_docker_api' else '1.51 1.51')
    if args[0] == 'tag' and args[-1] == 'boardbuddy-backend-rollback:stg':
        assert args[1] == previous_id
        state['rollback_tagged'] = True
        event('tag_preserved')
        finish()
    if args[0] == 'pull':
        assert not (Path(os.environ['DEPLOY_DIR']) / '.env.rollback').exists()
        event('image_pulled')
        finish(code=1 if scenario == 'pull_failure' else 0)
    if args[0] == 'container':
        if args[1] == 'ls':
            assert args[2:] == ['--all', '--quiet', '--filter', 'ancestor=arigaio/mysql:8.4',
                                '--filter', 'status=created', '--filter', 'status=exited', '--filter', 'status=dead']
            finish('atlas-stopped' if 'atlas_container_removed' not in state['events'] else '')
        assert args == ['container', 'rm', '--volumes', 'atlas-stopped'], args
        event('atlas_container_removed')
        finish()
    if args[0] == 'volume':
        assert args == ['volume', 'prune', '--force'], args
        event('anonymous_volume_cleanup')
        if scenario == 'interrupt_post_deploy_cleanup' and 'candidate_stop' in state['events']:
            os.kill(os.getppid(), signal.SIGTERM)
        finish()
    if args[0] != 'image':
        return
    if args[1] == 'ls':
        assert args[2:] == ['--no-trunc', '--format', '{{.Repository}} {{.Tag}} {{.ID}}'], args
        target_repo, target_tag = os.environ['TARGET_IMAGE'].rsplit(':', 1)
        rollback_id = previous_id if state.get('rollback_tagged') else 'sha256:prior-rollback'
        images = [
            (REPOSITORY, f'stg-{"a" * 40}', previous_id),
            (REPOSITORY, f'stg-{"b" * 40}', 'sha256:target'),
            (REPOSITORY, f'stg-{"c" * 40}', 'sha256:target'),
            (REPOSITORY, f'stg-{"d" * 40}', 'sha256:stale'),
            (REPOSITORY, f'stg-{"e" * 40}', 'sha256:prior-rollback'),
            (REPOSITORY, f'prod-{"f" * 40}', 'sha256:other-env'),
            (REPOSITORY, 'stg-latest', 'sha256:latest'),
            ('mysql', '8.4.10', 'sha256:db'),
            ('arigaio/mysql', '8.4', 'sha256:atlas'),
            ('boardbuddy-backend-rollback', 'stg', rollback_id),
            (target_repo, target_tag, 'sha256:target'),
        ]
        removed = state.get('removed_image_tags', [])
        finish('\n'.join(f'{repo} {tag} {image_id}' for repo, tag, image_id in images
                         if f'{repo}:{tag}' not in removed))
    if args[1] == 'rm':
        permitted = [release_ref('d')]
        if state.get('rollback_tagged'):
            permitted.append(release_ref('e'))
        assert len(args) == 3 and args[-1] in permitted, args
        state.setdefault('removed_image_tags', []).append(args[-1])
        event('stale_image_removed')
        finish()
    assert args == ['image', 'prune', '--force'], args
    event('dangling_cleanup')
    finish()


def fake_atlas_plan(scenario):
    """SQL the fake Atlas plans: additive by default, a drop for guard scenarios."""
    if scenario == 'empty_plan':
        return []
    if scenario in ['unapproved_drop', 'approved_drop']:
        return ['CREATE TABLE `fake_new` (`id` bigint NOT NULL, PRIMARY KEY (`id`))', 'DROP TABLE `season_passes`']
    return ['CREATE TABLE `fake_new` (`id` bigint NOT NULL, PRIMARY KEY (`id`))']
