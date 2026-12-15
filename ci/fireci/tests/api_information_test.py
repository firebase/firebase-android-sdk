# Copyright 2026 Google LLC
#
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
# You may obtain a copy of the License at
#
#      http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.

import unittest
from unittest import mock

from click.testing import CliRunner
import requests

from fireci.internal import main
from fireciplugins import api_information
from .fileutil import (
    Artifact,
    create_artifacts,
    in_tempdir,
)


class ApiInformationTest(unittest.TestCase):
  runner = CliRunner()

  @mock.patch.object(api_information.requests, 'post')
  def test_post_pr_comment_sends_expected_request(self, mock_post):
    mock_response = mock.Mock()
    mock_post.return_value = mock_response

    api_information._post_pr_comment(
        'test-token',
        'firebase/firebase-android-sdk',
        1234,
        'API surface changed',
    )

    mock_post.assert_called_once_with(
        'https://api.github.com/repos/firebase/firebase-android-sdk/issues/1234/comments',
        headers={
            'Authorization': 'Bearer test-token',
            'Accept': 'application/vnd.github+json',
            'X-GitHub-Api-Version': '2022-11-28',
        },
        json={'body': 'API surface changed'},
        timeout=30,
    )
    mock_response.raise_for_status.assert_called_once_with()

  @mock.patch.object(api_information.requests, 'post')
  def test_post_pr_comment_raises_on_http_error(self, mock_post):
    mock_response = mock.Mock()
    mock_response.raise_for_status.side_effect = requests.HTTPError('403 Forbidden')
    mock_post.return_value = mock_response

    with self.assertRaises(requests.HTTPError):
      api_information._post_pr_comment(
          'test-token',
          'firebase/firebase-android-sdk',
          1234,
          'API surface changed',
      )

  @mock.patch.object(api_information.requests, 'post')
  def test_post_pr_comment_rejects_invalid_inputs(self, mock_post):
    invalid_repos = [
        'firebase',
        'firebase/repo/extra',
        '../firebase',
        'firebase/..',
        'firebase/repo?foo=bar',
        'https://evil.example/a/b',
    ]
    for repo_name in invalid_repos:
      with self.subTest(repo_name=repo_name):
        with self.assertRaises(ValueError):
          api_information._post_pr_comment('test-token', repo_name, 123, 'body')

    for issue_number in (0, -1, True, 1.5):
      with self.subTest(issue_number=issue_number):
        with self.assertRaises(ValueError):
          api_information._post_pr_comment(
              'test-token', 'firebase/firebase-android-sdk', issue_number, 'body'
          )

    for auth_token in ('', 'bad\ntoken', 'bad\rtoken'):
      with self.subTest(auth_token=repr(auth_token)):
        with self.assertRaises(ValueError) as ctx:
          api_information._post_pr_comment(
              auth_token, 'firebase/firebase-android-sdk', 123, 'body'
          )
        if auth_token:
          self.assertNotIn(auth_token, str(ctx.exception))

    mock_post.assert_not_called()

  @in_tempdir
  @mock.patch.object(api_information.requests, 'post')
  @mock.patch.object(api_information.gradle, 'run')
  def test_api_information_posts_comment_and_exits_on_changes(
      self, mock_gradle_run, mock_post):
    create_artifacts(
        Artifact(
            'build/apiinfo/firebase-common',
            content=(
                'some info line\n'
                'prefix error: Added class Foo\n'
                'prefix warning: Deprecated method bar\n'
            ),
        )
    )
    mock_post.return_value = mock.Mock()

    result = self.runner.invoke(
        main,
        [
            'api_information',
            '--issue_number=42',
            '--repo_name=firebase/firebase-android-sdk',
            '--auth_token=test-token',
        ],
    )

    self.assertEqual(result.exit_code, 1)
    mock_gradle_run.assert_called_once_with(
        'apiInformation', '--continue', check=False
    )
    mock_post.assert_called_once()
    call_args, call_kwargs = mock_post.call_args
    self.assertEqual(
        call_args[0],
        'https://api.github.com/repos/firebase/firebase-android-sdk/issues/42/comments',
    )
    body = call_kwargs['json']['body']
    self.assertIn('The public api surface has changed for the subproject firebase-common:', body)
    self.assertIn('error: Added class Foo\n', body)
    self.assertIn('warning: Deprecated method bar\n', body)
    self.assertIn('generateApiTxtFile', body)

  @in_tempdir
  @mock.patch.object(api_information.requests, 'post')
  @mock.patch.object(api_information.gradle, 'run')
  def test_api_information_succeeds_without_comment_when_no_changes(
      self, mock_gradle_run, mock_post):
    create_artifacts(
        Artifact('build/apiinfo/firebase-common', content='no issues found\n')
    )

    result = self.runner.invoke(
        main,
        [
            'api_information',
            '--issue_number=42',
            '--repo_name=firebase/firebase-android-sdk',
            '--auth_token=test-token',
        ],
    )

    self.assertEqual(result.exit_code, 0)
    mock_gradle_run.assert_called_once_with(
        'apiInformation', '--continue', check=False
    )
    mock_post.assert_not_called()
